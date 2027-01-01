package com.homeservice.api.communications;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * One page of follow-up tasks, earliest due first. Tasks of records the caller may not see are left
 * out, so a page may hold fewer items than asked for while {@code next} is set.
 */
public record FollowUpTaskPage(List<FollowUpTaskView> items, @Nullable PagePosition next) {

}
