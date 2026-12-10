package com.example.desporto24.repository.company;

import com.example.desporto24.model.company.CompanyVenue;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompanyVenueRepository extends JpaRepository<CompanyVenue, Long> {
    List<CompanyVenue> findByCompanyIdOrderByCreatedAtAsc(Long companyId);
    Optional<CompanyVenue> findByVenueId(Long venueId);
    Optional<CompanyVenue> findByCompanyIdAndVenueId(Long companyId, Long venueId);
}
