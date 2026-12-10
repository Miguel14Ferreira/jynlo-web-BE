package com.example.desporto24.repository.company;

import com.example.desporto24.model.company.CompanyPost;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface CompanyPostRepository extends JpaRepository<CompanyPost, Long> {
    List<CompanyPost> findByCompanyIdOrderByCreatedAtDesc(Long companyId, Pageable page);
    List<CompanyPost> findByCompanyIdInOrderByCreatedAtDesc(Collection<Long> companyIds, Pageable page);
    long countByCompanyId(Long companyId);
}
