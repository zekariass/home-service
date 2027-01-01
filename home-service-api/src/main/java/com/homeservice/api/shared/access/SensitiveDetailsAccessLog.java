package com.homeservice.api.shared.access;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.market.MarketScope;

/**
 * What a module calls before it shows sensitive household details to staff or a provider
 * (support.yaml, ACCESS LOG): records the accesses through the {@link SensitiveDetailsAccessRecorder}
 * bean, or throws. FAIL CLOSED: without a recorder bean, or when it fails, it throws
 * {@link AccessLogUnavailableException}, and the caller shows nothing. Works in the caller's market
 * scope; see {@link SensitiveDetailsAccessRecorder} for the transaction it needs.
 */
@Component
public class SensitiveDetailsAccessLog {

	private static final Logger log = LoggerFactory.getLogger(SensitiveDetailsAccessLog.class);

	private final ObjectProvider<SensitiveDetailsAccessRecorder> recorders;

	SensitiveDetailsAccessLog(ObjectProvider<SensitiveDetailsAccessRecorder> recorders) {
		this.recorders = recorders;
	}

	/**
	 * Records the accesses; nothing when there are none.
	 * @throws AccessLogUnavailableException if they cannot be recorded
	 */
	public void record(List<SensitiveDetailsAccess> accesses) {
		if (accesses.isEmpty()) {
			return;
		}
		MarketScope.require();
		SensitiveDetailsAccessRecorder recorder = this.recorders.getIfUnique();
		if (recorder == null) {
			log.warn("Withholding sensitive household details: no access-log recorder is configured");
			throw new AccessLogUnavailableException(null);
		}
		try {
			recorder.record(accesses);
		}
		catch (AccessLogUnavailableException ex) {
			throw ex;
		}
		catch (RuntimeException ex) {
			log.warn("Withholding sensitive household details: the access could not be recorded ({})",
					ex.getClass().getName());
			throw new AccessLogUnavailableException(ex);
		}
	}

	/** {@link #record(List)} for one access. */
	public void record(SensitiveDetailsAccess access) {
		record(List.of(access));
	}

}
