package com.example.desporto24.model.dto.session;

import com.example.desporto24.enumeration.SessionStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Information safe to show to guests without a Jynlo account.
 * Normal public preview excludes the exact location, identities and community data.
 * Only the validated 256-bit invitation preview may include its meeting address.
 */
public record SessionPublicPreviewResponse(
        Long id,
        String sport,
        String city,
        Instant gameDate,
        Integer maxParticipants,
        Integer participantCount,
        BigDecimal priceAmount,
        SessionStatus status,
        String gamePhoto,
        String venueName,
        String address,
        Double latitude,
        Double longitude,
        /** Invitation preview only: a private community game, its community and season (it counts for the ranking). */
        Boolean privateGame,
        String communityName,
        String seasonName,
        /** Ordinary public preview: the centre of the coarse zone (never the exact place), for a small map. */
        Double approxLatitude,
        Double approxLongitude,
        /** Invitation preview only: the organiser accepts only players with a Jynlo account. */
        Boolean accountsOnly
) {
    public SessionPublicPreviewResponse(Long id, String sport, String city, Instant gameDate,
                                        Integer maxParticipants, Integer participantCount,
                                        BigDecimal priceAmount, SessionStatus status, String gamePhoto,
                                        String venueName, String address, Double latitude, Double longitude,
                                        Boolean privateGame, String communityName, String seasonName,
                                        Double approxLatitude, Double approxLongitude) {
        this(id,sport,city,gameDate,maxParticipants,participantCount,priceAmount,status,gamePhoto,
                venueName,address,latitude,longitude,privateGame,communityName,seasonName,
                approxLatitude,approxLongitude,null);
    }
    public SessionPublicPreviewResponse(Long id, String sport, String city, Instant gameDate,
                                        Integer maxParticipants, Integer participantCount,
                                        BigDecimal priceAmount, SessionStatus status, String gamePhoto,
                                        String venueName, String address, Double latitude, Double longitude,
                                        Boolean privateGame, String communityName, String seasonName) {
        this(id,sport,city,gameDate,maxParticipants,participantCount,priceAmount,status,gamePhoto,
                venueName,address,latitude,longitude,privateGame,communityName,seasonName,null,null,null);
    }
    public SessionPublicPreviewResponse(Long id, String sport, String city, Instant gameDate,
                                        Integer maxParticipants, Integer participantCount,
                                        BigDecimal priceAmount, SessionStatus status, String gamePhoto,
                                        String venueName, String address, Double latitude, Double longitude) {
        this(id,sport,city,gameDate,maxParticipants,participantCount,priceAmount,
                status,gamePhoto,venueName,address,latitude,longitude,null,null,null);
    }
    // Existing test and application constructors remain source-compatible.
    public SessionPublicPreviewResponse(Long id, String sport, String city, Instant gameDate,
                                        Integer maxParticipants, Integer participantCount,
                                        BigDecimal priceAmount, SessionStatus status, String gamePhoto,
                                        String venueName, String address) {
        this(id,sport,city,gameDate,maxParticipants,participantCount,priceAmount,
                status,gamePhoto,venueName,address,null,null);
    }
    // Keep the unauthenticated public preview safe and existing constructors compatible.
    public SessionPublicPreviewResponse(Long id, String sport, String city, Instant gameDate,
                                        Integer maxParticipants, Integer participantCount,
                                        BigDecimal priceAmount, SessionStatus status, String gamePhoto) {
        this(id,sport,city,gameDate,maxParticipants,participantCount,priceAmount,
                status,gamePhoto,null,null,null,null);
    }
}
