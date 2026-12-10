package com.example.desporto24.repository.company;

import com.example.desporto24.model.company.CompanyMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompanyMemberRepository extends JpaRepository<CompanyMember, Long> {
    List<CompanyMember> findByUsernameIgnoreCase(String username);
    List<CompanyMember> findByCompanyIdOrderByCreatedAtAsc(Long companyId);
    Optional<CompanyMember> findByCompanyIdAndUsernameIgnoreCase(Long companyId, String username);
    long countByCompanyIdAndRole(Long companyId, CompanyMember.Role role);
}
