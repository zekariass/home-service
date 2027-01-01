package com.homeservice.api.markets;

/**
 * A rounding mode of a settings section (markets.yaml CustomerRounding.mode, AdminTax.roundingMode).
 * There is no default mode (AGENTS.md): every section that rounds names one.
 */
public enum SettingsRoundingMode {

	UP, DOWN, HALF_UP, HALF_EVEN

}
