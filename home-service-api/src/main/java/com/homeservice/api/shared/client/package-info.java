/**
 * The client a request comes from, published to every module as the {@code client} named
 * interface: the website server's credential and the visitor address it forwards (contract
 * shared.yaml, {@code websiteServer} and {@code ClientIp}).
 * <p>
 * The website's server calls the API for many visitors. It authenticates with its own key in
 * {@code X-Service-Key} and forwards the visitor's address in {@code X-Client-IP}, so per-client
 * rate limits (billing's payment links, identity's sign-in and step-up) count visitors rather than
 * the website. {@link com.homeservice.api.shared.client.ClientAddresses} trusts that address only
 * with a valid key, checked by {@link com.homeservice.api.shared.client.WebsiteServerKeys};
 * otherwise the connection's address is used. Neither header's value is ever logged.
 */
@NamedInterface("client")
@NullMarked
package com.homeservice.api.shared.client;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
