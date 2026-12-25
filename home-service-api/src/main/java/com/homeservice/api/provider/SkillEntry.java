package com.homeservice.api.provider;

import org.jspecify.annotations.Nullable;

/** A skill and, once certified, its level. */
public record SkillEntry(String code, @Nullable String certificationLevel) {
}
