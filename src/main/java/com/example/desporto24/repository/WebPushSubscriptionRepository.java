package com.example.desporto24.repository;

import com.example.desporto24.model.WebPushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface WebPushSubscriptionRepository extends JpaRepository<WebPushSubscription, Long> {
    Optional<WebPushSubscription> findByEndpoint(String endpoint);
    List<WebPushSubscription> findTop10ByUsernameOrderByUpdatedAtDesc(String username);
    long countByUsername(String username);
}
