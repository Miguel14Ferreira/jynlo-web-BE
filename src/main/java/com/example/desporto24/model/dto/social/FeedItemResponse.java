package com.example.desporto24.model.dto.social;

import java.time.Instant;

public record FeedItemResponse(
        String type,
        Long postId,
        String authorUsername,
        String authorDisplayName,
        String authorProfilePicUrl,
        String content,
        String imageUrl,
        Instant createdAt,
        Long sessionId,
        String sport,
        String city,
        Instant gameDate,
        long likeCount,
        boolean likedByMe,
        long commentCount,
        String sessionImageUrl,
        String videoUrl,
        boolean hideLikers,
        java.util.List<PublicPostMediaResponse> extraMedia,
        String location,
        /** «Participou num jogo» with a recorded result: the author's side first (null when no score was typed). */
        Integer resultScoreFor,
        Integer resultScoreAgainst,
        /** WIN, DRAW or LOSS for the author; null when the game has no recorded result. */
        String resultOutcome,
        /** The author was the game's MVP. */
        boolean resultMvp
) {
    public FeedItemResponse(
            String type, Long postId, String authorUsername, String authorDisplayName,
            String authorProfilePicUrl, String content, String imageUrl, Instant createdAt,
            Long sessionId, String sport, String city, Instant gameDate, long likeCount,
            boolean likedByMe, long commentCount, String sessionImageUrl, String videoUrl,
            boolean hideLikers, java.util.List<PublicPostMediaResponse> extraMedia, String location) {
        this(type, postId, authorUsername, authorDisplayName, authorProfilePicUrl,
                content, imageUrl, createdAt, sessionId, sport, city, gameDate,
                likeCount, likedByMe, commentCount, sessionImageUrl, videoUrl,
                hideLikers, extraMedia, location, null, null, null, false);
    }
    /** Compatibility for existing builders and historic activity responses. */
    public FeedItemResponse(
            String type, Long postId, String authorUsername, String authorDisplayName,
            String authorProfilePicUrl, String content, String imageUrl, Instant createdAt,
            Long sessionId, String sport, String city, Instant gameDate, long likeCount,
            boolean likedByMe, long commentCount, String sessionImageUrl, String videoUrl,
            boolean hideLikers, java.util.List<PublicPostMediaResponse> extraMedia) {
        this(type, postId, authorUsername, authorDisplayName, authorProfilePicUrl,
                content, imageUrl, createdAt, sessionId, sport, city, gameDate,
                likeCount, likedByMe, commentCount, sessionImageUrl, videoUrl,
                hideLikers, extraMedia, null);
    }
    public FeedItemResponse(String type, Long postId, String authorUsername,
            String authorDisplayName, String authorProfilePicUrl, String content, String imageUrl,
            java.time.Instant createdAt, Long sessionId, String sport, String city,
            java.time.Instant gameDate, long likeCount, boolean likedByMe, long commentCount,
            String sessionImageUrl, String videoUrl, boolean hideLikers) {
        this(type, postId, authorUsername, authorDisplayName, authorProfilePicUrl, content,
                imageUrl, createdAt, sessionId, sport, city, gameDate, likeCount, likedByMe,
                commentCount, sessionImageUrl, videoUrl, hideLikers, java.util.List.of(), null);
    }
}
