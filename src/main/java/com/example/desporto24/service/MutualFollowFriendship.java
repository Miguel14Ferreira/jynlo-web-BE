package com.example.desporto24.service;

import com.example.desporto24.model.Friend;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.social.ProfileFollow;
import com.example.desporto24.repository.FriendRepository;
import com.example.desporto24.repository.social.ProfileFollowRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Date;

/**
 * Friends are people who follow each other (there is no separate friend request any more).
 * Every follow/unfollow keeps the friend connection — used by chats, message requests and
 * "Amigos" — in step with the follows.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class MutualFollowFriendship {
    private final ProfileFollowRepository follows;
    private final FriendRepository friends;

    /** After a follow or unfollow between a and b. */
    public void sync(Profile a, Profile b) {
        if (a == null || b == null || a.getId() == null || b.getId() == null || a.getId().equals(b.getId())) return;
        boolean mutual = follows.existsByFollowerIdAndFollowingId(a.getId(), b.getId())
                && follows.existsByFollowerIdAndFollowingId(b.getId(), a.getId());
        var existing = friends.findConnection(a.getId(), b.getId());
        if (mutual && existing.isEmpty()) {
            Friend friend = new Friend();
            friend.setCreatedAt(new Date());
            friend.setProfile1(a);
            friend.setProfile2(b);
            friend.setChatBlocked(false);
            friends.save(friend);
        } else if (!mutual) {
            existing.ifPresent(friends::delete);
        }
    }

    /** An old friend request that is accepted (or a friendship made elsewhere) means following both ways. */
    public void followBothWays(Profile a, Profile b) {
        if (a == null || b == null || a.getId() == null || b.getId() == null || a.getId().equals(b.getId())) return;
        if (!follows.existsByFollowerIdAndFollowingId(a.getId(), b.getId()))
            follows.save(ProfileFollow.builder().follower(a).following(b).createdAt(Instant.now()).build());
        if (!follows.existsByFollowerIdAndFollowingId(b.getId(), a.getId()))
            follows.save(ProfileFollow.builder().follower(b).following(a).createdAt(Instant.now()).build());
    }

    /** Removing a friend stops following each other. */
    public void unfollowBothWays(Profile a, Profile b) {
        if (a == null || b == null || a.getId() == null || b.getId() == null) return;
        follows.deleteByFollowerIdAndFollowingId(a.getId(), b.getId());
        follows.deleteByFollowerIdAndFollowingId(b.getId(), a.getId());
    }
}
