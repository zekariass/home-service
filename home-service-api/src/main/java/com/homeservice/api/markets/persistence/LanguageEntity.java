package com.homeservice.api.markets.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A language (platform reference data, keyed by its BCP 47 tag). */
@Entity
@Table(name = "languages")
public class LanguageEntity {

	@Id
	@Column(name = "code", length = 35)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	/** ISO 15924 script code, for example {@code Ethi} for Amharic. */
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "script", nullable = false, length = 4)
	private String script;

	/** For JPA. */
	protected LanguageEntity() {
		this.code = "";
		this.name = "";
		this.script = "";
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public String getScript() {
		return script;
	}

}
