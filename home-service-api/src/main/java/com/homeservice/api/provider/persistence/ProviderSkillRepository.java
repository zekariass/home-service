package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderSkillRepository extends JpaRepository<ProviderSkillEntity, UUID> {

	List<ProviderSkillEntity> findByProviderIdOrderBySkillCodeAsc(UUID providerId);

	List<ProviderSkillEntity> findByProviderIdInOrderBySkillCodeAsc(Collection<UUID> providerIds);

}
