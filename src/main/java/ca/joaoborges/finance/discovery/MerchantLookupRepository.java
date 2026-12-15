package ca.joaoborges.finance.discovery;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

import java.util.Optional;

@RepositoryRestResource(exported = false)
public interface MerchantLookupRepository extends JpaRepository<MerchantLookup, Long> {

    Optional<MerchantLookup> findByDescriptorKey(String descriptorKey);

}
