/**
 * The markets module's REST API, {@code /api/v1/markets}, as specified in
 * {@code contracts/openapi/modules/markets.yaml}. Internal to the module.
 * <p>
 * Controllers call only the module's published service and return response records from this
 * package, mapped by hand from the service's view records. Entities never reach this layer.
 */
@NullMarked
package com.homeservice.api.markets.web;

import org.jspecify.annotations.NullMarked;
