package com.example.desporto24.repository.company;

import com.example.desporto24.model.company.CompanyFollow;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompanyFollowRepository extends JpaRepository<CompanyFollow, Long> {
    Optional<CompanyFollow> findByCompanyIdAndUsernameIgnoreCase(Long companyId, String username);
    long countByCompanyIdAndAcceptedTrue(Long companyId);
    List<CompanyFollow> findByCompanyIdAndAcceptedFalseOrderByCreatedAtAsc(Long companyId);
    List<CompanyFollow> findByUsernameIgnoreCaseAndAcceptedTrue(String username);
}
