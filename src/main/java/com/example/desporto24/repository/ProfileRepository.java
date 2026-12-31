package com.example.desporto24.repository;
import com.example.desporto24.model.Profile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
@Transactional(readOnly = true)
public interface ProfileRepository extends JpaRepository<Profile, Long> {
     /** Exclude anonymized accounts; never count deleted profiles as registered people. */
     @Query("select count(p) from Profile p where p.reviewAccount = false and (p.email is null or lower(p.email) not like '%@deleted.invalid')")
     long countRegisteredProfiles();

     @Query("select count(p) from Profile p where p.enabled = true and p.reviewAccount = false and (p.email is null or lower(p.email) not like '%@deleted.invalid')")
     long countEnabledRegisteredProfiles();

     @Query("select count(p) from Profile p where p.joinDate >= :since and p.reviewAccount = false and (p.email is null or lower(p.email) not like '%@deleted.invalid')")
     long countRegistrationsSince(@Param("since") java.util.Date since);

     /** Recent logins are NOT an online-presence metric. */
     @Query("select count(p) from Profile p where p.lastLoginDate >= :since and (p.email is null or lower(p.email) not like '%@deleted.invalid')")
     long countRecentLoginsSince(@Param("since") java.util.Date since);

     Optional<Profile> findUserByEmail(String email);
     Optional<Profile> findUserByEmailIgnoreCase(String email);
     /** At most two: case-folded duplicate emails must fail login closed. */
     List<Profile> findTop2ByEmailIgnoreCase(String email);
     Optional<Profile> findUserByUsername(String username);
     Optional<Profile> findUserByUsernameIgnoreCase(String username);
     /** Serialize session-only outbound chat quotas across application instances. */
     @Lock(LockModeType.PESSIMISTIC_WRITE)
     @Query("SELECT p FROM Profile p WHERE LOWER(p.username) = LOWER(:username)")
     Optional<Profile> lockForSessionChatQuota(@Param("username") String username);
     Optional<Profile> findUserByPhone(String phone);
     Optional<Profile> findUserByOldEmail(String email);
     Optional<Profile> findUserByUserId(String userId);
     @Lock(LockModeType.PESSIMISTIC_WRITE)
     @Query("SELECT p FROM Profile p WHERE p.id = :id")
     Optional<Profile> findForRoleChange(@Param("id") Long id);

     @Lock(LockModeType.PESSIMISTIC_WRITE)
     @Query("SELECT p FROM Profile p WHERE p.id = :id")
     Optional<Profile> lockForCommunityQuota(@Param("id") Long id);

     Optional<Profile> findByGoogleSubject(String googleSubject);

     Optional<Profile> findByAppleSubject(String appleSubject);

     Optional<Profile> findByFacebookSubject(String facebookSubject);

     @Query(value = "SELECT p " +
             "FROM Profile p " +
             "WHERE p.username = :username " +
             "LIMIT 10", nativeQuery = true)
     List<Profile> searchProfile(@Param("username") String username);

     @Query("""
             SELECT p
             FROM Profile p
             WHERE LOWER(p.username) <> LOWER(:actorUsername)
               AND p.enabled = true
               AND (
                    :name = ''
                    OR CAST(FUNCTION('translate', LOWER(COALESCE(p.username, '')), :accents, :plain) AS String) LIKE CONCAT('%', :name, '%')
                    OR CAST(FUNCTION('translate', LOWER(COALESCE(p.fullName, '')), :accents, :plain) AS String) LIKE CONCAT('%', :name, '%')
                    OR CAST(FUNCTION('translate', LOWER(COALESCE(p.nickname, '')), :accents, :plain) AS String) LIKE CONCAT('%', :name, '%')
               )
               AND (
                    :sport = ''
                    OR LOWER(COALESCE(p.favoriteSports, '')) LIKE CONCAT('%', :sport, '%')
               )
               AND (
                    :location = ''
                    OR LOWER(COALESCE(p.location, '')) LIKE CONCAT('%', :location, '%')
               )
               AND (
                    :skillLevel = ''
                    OR LOWER(COALESCE(p.skillLevel, '')) = :skillLevel
               )
             ORDER BY p.id DESC
             """)
     List<Profile> searchPublicCandidatesFolded(
             @Param("actorUsername") String actorUsername,
             @Param("name") String name,
             @Param("sport") String sport,
             @Param("location") String location,
             @Param("skillLevel") String skillLevel,
             @Param("accents") String accents,
             @Param("plain") String plain,
             Pageable pageable);

     /** Letters folded for name search: "João" matches "joao", "Tomás" matches "tomas". */
     String SEARCH_ACCENTS = "áàâãäåéèêëíìîïóòôõöúùûüçñý";
     String SEARCH_PLAIN = "aaaaaaeeeeiiiiooooouuuucny";

     /** Name search ignores accents; `name` must already be lower-case and without accents. */
     default List<Profile> searchPublicCandidates(String actorUsername, String name, String sport, String location,
                                                  String skillLevel, Pageable pageable) {
          return searchPublicCandidatesFolded(actorUsername, name, sport, location, skillLevel, SEARCH_ACCENTS, SEARCH_PLAIN, pageable);
     }

     @Query("""
             SELECT p FROM Profile p
             WHERE (p.email IS NULL OR LOWER(p.email) NOT LIKE '%@deleted.invalid')
               AND (
                    LOWER(COALESCE(p.username, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.fullName, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.nickname, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.email, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
               )
             ORDER BY p.joinDate DESC NULLS LAST, p.id DESC
             """)
     Slice<Profile> searchAdminPlayers(@Param("name") String name, Pageable pageable);

     /** Same as {@link #searchAdminPlayers} without the app-store review/test robot accounts. */
     @Query("""
             SELECT p FROM Profile p
             WHERE (p.email IS NULL OR LOWER(p.email) NOT LIKE '%@deleted.invalid')
               AND p.reviewAccount = false
               AND (
                    LOWER(COALESCE(p.username, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.fullName, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.nickname, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
                    OR LOWER(COALESCE(p.email, '')) LIKE CONCAT('%', :name, '%') ESCAPE '!'
               )
             ORDER BY p.joinDate DESC NULLS LAST, p.id DESC
             """)
     Slice<Profile> searchAdminPlayersWithoutStoreTests(@Param("name") String name, Pageable pageable);

     @Query("SELECT p FROM Profile p WHERE LOWER(p.username) <> LOWER(:username) AND p.enabled = true ORDER BY p.id DESC")
     List<Profile> discoverProfiles(@Param("username") String username, Pageable pageable);
    /** Newest accounts first, for the administration list of recent sign-ups. */
    java.util.List<Profile> findByJoinDateAfterOrderByJoinDateDesc(java.util.Date after, org.springframework.data.domain.Pageable pageable);
}
