package com.example.desporto24.repository.community;

import com.example.desporto24.model.community.CommunityPlayerRename;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CommunityPlayerRenameRepository extends JpaRepository<CommunityPlayerRename, Long> {
    List<CommunityPlayerRename> findTop50ByCommunityIdOrderByChangedAtDesc(Long communityId);
}
