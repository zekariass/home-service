package com.homeservice.api.communications;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** One page of a record's contacts, newest first; {@code next} is null on the last page. */
public record ContactPage(List<ContactView> items, @Nullable PagePosition next) {

}
