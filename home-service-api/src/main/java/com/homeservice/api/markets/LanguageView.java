package com.homeservice.api.markets;

/**
 * A language a market supports.
 *
 * @param code BCP 47 tag, for example {@code am}
 * @param name English reference name
 * @param script ISO 15924 script code, for example {@code Ethi}
 */
public record LanguageView(String code, String name, String script) {

}
