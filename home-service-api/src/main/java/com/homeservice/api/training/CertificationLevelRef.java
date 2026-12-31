package com.homeservice.api.training;

/**
 * A certification level of a skill, one that requires a module (training.yaml
 * CertificationLevelRef). Certification paths arrive with P1.T1b: until then no level requires a
 * module.
 */
public record CertificationLevelRef(String skillCode, String levelCode) {
}
