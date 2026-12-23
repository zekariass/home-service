/**
 * Web infrastructure applied to every request: correlation IDs and RFC 9457 problem-details
 * error responses. Internal to the shared module; other modules never call it directly.
 */
@NullMarked
package com.homeservice.api.shared.web;

import org.jspecify.annotations.NullMarked;
