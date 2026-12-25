package com.homeservice.api.booking;

/**
 * How an offer version provides the provider (Design §6.2, §8.6): assigned by operations after
 * payment, or a provider held for the offer until it expires.
 */
public enum ProviderArrangementKind {

	TO_BE_ASSIGNED, PROVISIONALLY_ALLOCATED

}
