package com.example.desporto24.repository.company;

import com.example.desporto24.model.company.Company;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CompanyRepository extends JpaRepository<Company, Long> {
    Optional<Company> findByHandleIgnoreCase(String handle);

    @Query("select c from Company c where c.verified = true and (lower(c.name) like lower(concat('%', :q, '%')) "
            + "or lower(c.handle) like lower(concat('%', :q, '%'))) order by c.name")
    List<Company> searchVerified(@Param("q") String q, Pageable page);
}
