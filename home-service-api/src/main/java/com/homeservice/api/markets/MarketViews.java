package com.homeservice.api.markets;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.homeservice.api.markets.persistence.AddressFieldEntity;
import com.homeservice.api.markets.persistence.BusinessHoursEntity;
import com.homeservice.api.markets.persistence.CityEntity;
import com.homeservice.api.markets.persistence.CoverageZoneEntity;
import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.IdTypeEntity;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.LegalDocumentEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.PublicHolidayEntity;
import com.homeservice.api.markets.persistence.SubCityEntity;
import com.homeservice.api.markets.persistence.TranslatedName;

/** Maps entities to the published view records. Entities never leave the module. */
final class MarketViews {

	private MarketViews() {
	}

	static MarketView of(MarketEntity market) {
		return new MarketView(Objects.requireNonNull(market.getId(), "id"), market.getCode(), market.getName(),
				of(market.getDefaultCurrency()), market.getLanguages().stream().map(MarketViews::of).toList(),
				market.getTimeZone(), market.isActive());
	}

	static CurrencyView of(CurrencyEntity currency) {
		return new CurrencyView(currency.getCode(), currency.getExponent(), currency.getName());
	}

	static LanguageView of(LanguageEntity language) {
		return new LanguageView(language.getCode(), language.getName(), language.getScript());
	}

	static CityView of(CityEntity city) {
		return new CityView(Objects.requireNonNull(city.getId(), "id"), Objects.requireNonNull(city.getMarketId(), "marketId"),
				city.getName(), city.getTimeZone(), city.isActive(), names(city.getNames()));
	}

	static SubCityView of(SubCityEntity subCity) {
		return new SubCityView(Objects.requireNonNull(subCity.getId(), "id"), subCity.getCityId(), subCity.getName(),
				names(subCity.getNames()));
	}

	static CoverageZoneView of(CoverageZoneEntity zone) {
		return new CoverageZoneView(Objects.requireNonNull(zone.getId(), "id"), zone.getCityId(), zone.getName(),
				zone.isIllustrative(), names(zone.getNames()));
	}

	static AddressFieldView of(AddressFieldEntity field) {
		return new AddressFieldView(field.getFieldKey(), field.getInputType(), field.isRequired(), field.getMaxLength(),
				names(field.getLabels()));
	}

	static IdTypeView of(IdTypeEntity idType) {
		return new IdTypeView(idType.getCode(), names(idType.getNames()));
	}

	static PublicHolidayView of(PublicHolidayEntity holiday) {
		return new PublicHolidayView(holiday.getCode(), holiday.getDateRule(), holiday.getRuleMonth(),
				holiday.getRuleDay(), holiday.getAnnouncedDates(), names(holiday.getNames()));
	}

	static BusinessHoursInterval of(BusinessHoursEntity interval) {
		return new BusinessHoursInterval(interval.getDayOfWeek(), interval.getOpensAt(), interval.getClosesAt(),
				interval.isIllustrative());
	}

	static LegalDocumentView of(LegalDocumentEntity document) {
		return new LegalDocumentView(document.getDocumentType(), document.getDocumentVersion(),
				document.getLanguageCode(), document.getTitle(), document.getBody(), document.getEffectiveFrom());
	}

	/** Translated names ordered by language code, so views and responses are deterministic. */
	static List<LocalizedName> names(Collection<TranslatedName> names) {
		return names.stream()
			.sorted(Comparator.comparing(TranslatedName::getLanguageCode))
			.map(name -> new LocalizedName(name.getLanguageCode(), name.getName(), name.isNeedsReview()))
			.toList();
	}

}
