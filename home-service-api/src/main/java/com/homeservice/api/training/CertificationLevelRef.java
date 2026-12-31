package com.homeservice.api.training;

/**
 * A certification level of a skill, one that requires a module (training.yaml
 * CertificationLevelRef).
 */
public record CertificationLevelRef(String skillCode, String levelCode) {
}
