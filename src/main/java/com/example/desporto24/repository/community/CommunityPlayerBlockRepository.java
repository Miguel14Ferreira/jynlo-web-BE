package com.example.desporto24.repository.community;

import com.example.desporto24.model.community.CommunityPlayerBlock;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CommunityPlayerBlockRepository extends JpaRepository<CommunityPlayerBlock, Long> {
    List<CommunityPlayerBlock> findByCommunityIdOrderByCreatedAtDesc(Long communityId);
    List<CommunityPlayerBlock> findByCommunityIdAndProfileId(Long communityId, Long profileId);
    List<CommunityPlayerBlock> findByCommunityIdAndCommunityPlayerId(Long communityId, Long communityPlayerId);
    List<CommunityPlayerBlock> findByCommunityIdAndNormalizedName(Long communityId, String normalizedName);
}
