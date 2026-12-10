package com.example.desporto24.service;

import com.example.desporto24.model.company.Company;
import com.example.desporto24.model.company.CompanyFollow;
import com.example.desporto24.model.company.CompanyMember;
import com.example.desporto24.model.company.CompanyPost;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.company.CompanyFollowRepository;
import com.example.desporto24.repository.company.CompanyMemberRepository;
import com.example.desporto24.repository.company.CompanyPostRepository;
import com.example.desporto24.repository.company.CompanyRepository;
import com.example.desporto24.repository.company.CompanyVenueRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import com.example.desporto24.storage.MediaStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The company profile: a normal profile, company version. @handle, logo, cover, description, its venues,
 * its members, posts in the company's name and followers. Private companies show members and posts only
 * to accepted followers; their venues always stay visible (players must find them to book).
 * Unverified companies are only visible to their own members.
 */
@Slf4j
@Service
public class CompanyProfileService {
    static final Pattern HANDLE = Pattern.compile("^[a-z0-9](?:[a-z0-9._]{1,28})[a-z0-9]$");
    static final int POSTS_PER_PAGE = 20;

    private final CompanyRepository companies;
    private final CompanyMemberRepository members;
    private final CompanyVenueRepository companyVenues;
    private final CompanyFollowRepository follows;
    private final CompanyPostRepository posts;
    private final VenueRepository venues;
    private final ProfileRepository profiles;
    @Autowired(required = false)
    private MediaStorage mediaStorage;

    public CompanyProfileService(CompanyRepository companies, CompanyMemberRepository members,
                                 CompanyVenueRepository companyVenues, CompanyFollowRepository follows,
                                 CompanyPostRepository posts, VenueRepository venues, ProfileRepository profiles) {
        this.companies = companies;
        this.members = members;
        this.companyVenues = companyVenues;
        this.follows = follows;
        this.posts = posts;
        this.venues = venues;
        this.profiles = profiles;
    }

    public record ProfileVenue(Long venueId, String name, String city, String sports) {}
    public record ProfileMember(String username, String displayName, String role) {}
    public record Post(Long id, Long companyId, String companyName, String companyHandle, String companyLogoUrl,
                       String body, Instant createdAt, boolean canDelete) {}
    public record Profile(Long id, String handle, String name, String kind, String description, String website,
                          String contactEmail, String contactPhone, boolean verified, String visibility,
                          String logoUrl, String coverUrl, List<ProfileVenue> venues, long followers,
                          int memberCount, List<ProfileMember> members, List<Post> posts, boolean locked,
                          String relation, boolean canManage, boolean canEdit) {}
    public record ProfileSettings(String handle, String visibility) {}
    public record Request(String username, String displayName, Instant requestedAt) {}
    public record SearchResult(Long id, String handle, String name, String kind, String logoUrl, int venues) {}

    /** key: numeric id or @handle. viewer may be null (signed out). */
    @Transactional(readOnly = true)
    public Profile profile(String key, String viewer) {
        Company c = byKey(key);
        CompanyMember me = viewer == null ? null : members.findByCompanyIdAndUsernameIgnoreCase(c.getId(), viewer).orElse(null);
        if (!c.isVerified() && me == null) throw notFound();
        CompanyFollow follow = viewer == null || me != null ? null
                : follows.findByCompanyIdAndUsernameIgnoreCase(c.getId(), viewer).orElse(null);
        String relation = me != null ? "MEMBER" : follow == null ? "NONE" : follow.isAccepted() ? "FOLLOWING" : "REQUESTED";
        boolean locked = c.getVisibility() == Company.Visibility.PRIVATE && !"MEMBER".equals(relation) && !"FOLLOWING".equals(relation);
        List<CompanyMember> team = members.findByCompanyIdOrderByCreatedAtAsc(c.getId());
        List<ProfileMember> memberViews = locked ? null : team.stream()
                .map(m -> new ProfileMember(m.getUsername(), displayName(m.getUsername()), m.getRole().name())).toList();
        List<Post> postViews = locked ? null : posts.findByCompanyIdOrderByCreatedAtDesc(c.getId(), PageRequest.of(0, POSTS_PER_PAGE))
                .stream().map(p -> post(p, c, me != null)).toList();
        return new Profile(c.getId(), c.getHandle(), c.getName(), c.getKind().name(), c.getDescription(), c.getWebsite(),
                c.getContactEmail(), c.getContactPhone(), c.isVerified(), c.getVisibility().name(), c.getLogoUrl(),
                c.getCoverUrl(), venueViews(c.getId()), follows.countByCompanyIdAndAcceptedTrue(c.getId()), team.size(),
                memberViews, postViews, locked, relation, me != null,
                me != null && me.getRole() == CompanyMember.Role.OWNER);
    }

    @Transactional
    public String follow(Long id, String username) {
        Company c = visibleCompany(id);
        requireProfile(username);
        if (members.findByCompanyIdAndUsernameIgnoreCase(id, username).isPresent()) return "MEMBER";
        CompanyFollow f = follows.findByCompanyIdAndUsernameIgnoreCase(id, username).orElse(null);
        if (f != null) return f.isAccepted() ? "FOLLOWING" : "REQUESTED";
        f = new CompanyFollow();
        f.setCompanyId(id);
        f.setUsername(username);
        f.setAccepted(c.getVisibility() == Company.Visibility.PUBLIC);
        f.setCreatedAt(Instant.now());
        follows.save(f);
        return f.isAccepted() ? "FOLLOWING" : "REQUESTED";
    }

    @Transactional
    public String unfollow(Long id, String username) {
        follows.findByCompanyIdAndUsernameIgnoreCase(id, username).ifPresent(follows::delete);
        return members.findByCompanyIdAndUsernameIgnoreCase(id, username).isPresent() ? "MEMBER" : "NONE";
    }

    @Transactional(readOnly = true)
    public List<Request> requests(Long id, String username) {
        requireMember(id, username);
        return follows.findByCompanyIdAndAcceptedFalseOrderByCreatedAtAsc(id).stream()
                .map(f -> new Request(f.getUsername(), displayName(f.getUsername()), f.getCreatedAt())).toList();
    }

    @Transactional
    public List<Request> decide(Long id, String username, String requester, boolean accept) {
        requireMember(id, username);
        CompanyFollow f = follows.findByCompanyIdAndUsernameIgnoreCase(id, clean(requester, 120).replaceFirst("^@", ""))
                .filter(x -> !x.isAccepted())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido não encontrado."));
        if (accept) { f.setAccepted(true); follows.save(f); } else follows.delete(f);
        return requests(id, username);
    }

    @Transactional
    public Post publish(Long id, String username, String body) {
        requireMember(id, username);
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) throw bad("Escreve alguma coisa.");
        if (text.length() > 2000) throw bad("A publicação pode ter até 2000 caracteres.");
        CompanyPost p = new CompanyPost();
        p.setCompanyId(id);
        p.setAuthorUsername(username);
        p.setBody(text);
        p.setCreatedAt(Instant.now());
        return post(posts.save(p), company(id), true);
    }

    @Transactional
    public void deletePost(Long id, Long postId, String username) {
        requireMember(id, username);
        CompanyPost p = posts.findById(postId).filter(x -> x.getCompanyId().equals(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada."));
        posts.delete(p);
    }

    /** Posts from the companies someone follows, newest first (feed card). */
    @Transactional(readOnly = true)
    public List<Post> following(String username) {
        List<Long> ids = follows.findByUsernameIgnoreCaseAndAcceptedTrue(username).stream().map(CompanyFollow::getCompanyId).toList();
        if (ids.isEmpty()) return List.of();
        List<Post> out = new ArrayList<>();
        for (CompanyPost p : posts.findByCompanyIdInOrderByCreatedAtDesc(ids, PageRequest.of(0, 10))) {
            companies.findById(p.getCompanyId()).filter(Company::isVerified).ifPresent(c -> out.add(post(p, c, false)));
        }
        return out;
    }

    @Transactional
    public ProfileSettings updateSettings(Long id, String username, ProfileSettings in) {
        requireOwner(id, username);
        Company c = company(id);
        String handle = in == null || in.handle() == null ? null : in.handle().strip().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
        if (handle != null && handle.isEmpty()) handle = null;
        if (handle != null) {
            if (!HANDLE.matcher(handle).matches()) {
                throw bad("O @nome tem de ter 3 a 30 letras minúsculas, números, pontos ou _.");
            }
            String h = handle;
            companies.findByHandleIgnoreCase(h).filter(o -> !o.getId().equals(id))
                    .ifPresent(o -> { throw bad("O @" + h + " já está a ser usado."); });
        }
        c.setHandle(handle);
        if (in != null && in.visibility() != null) {
            try { c.setVisibility(Company.Visibility.valueOf(in.visibility().toUpperCase(Locale.ROOT))); }
            catch (IllegalArgumentException e) { throw bad("Visibilidade inválida."); }
        }
        // Going public: pending requests become followers.
        if (c.getVisibility() == Company.Visibility.PUBLIC) {
            follows.findByCompanyIdAndAcceptedFalseOrderByCreatedAtAsc(id).forEach(f -> { f.setAccepted(true); follows.save(f); });
        }
        companies.save(c);
        return new ProfileSettings(c.getHandle(), c.getVisibility().name());
    }

    @Transactional
    public Profile uploadImage(Long id, String username, String kind, MultipartFile file) {
        requireOwner(id, username);
        if (mediaStorage == null) throw new IllegalStateException("Media storage is not configured");
        if (file == null || file.isEmpty()) throw bad("Escolhe uma imagem.");
        Company c = company(id);
        String folder = "companies/" + id + "/";
        String url = mediaStorage.storeCommunityPhoto(folder + kind + "-" + UUID.randomUUID(), file).toString();
        String old;
        if ("cover".equals(kind)) { old = c.getCoverUrl(); c.setCoverUrl(url); }
        else { old = c.getLogoUrl(); c.setLogoUrl(url); }
        companies.save(c);
        deleteImage(old, folder);
        return profile(String.valueOf(id), username);
    }

    @Transactional
    public Profile removeImage(Long id, String username, String kind) {
        requireOwner(id, username);
        Company c = company(id);
        String old;
        if ("cover".equals(kind)) { old = c.getCoverUrl(); c.setCoverUrl(null); }
        else { old = c.getLogoUrl(); c.setLogoUrl(null); }
        companies.save(c);
        deleteImage(old, "companies/" + id + "/");
        return profile(String.valueOf(id), username);
    }

    @Transactional(readOnly = true)
    public List<SearchResult> search(String q) {
        String term = clean(q, 60).replaceFirst("^@", "");
        if (term.length() < 2) return List.of();
        return companies.searchVerified(term, PageRequest.of(0, 10)).stream()
                .map(c -> new SearchResult(c.getId(), c.getHandle(), c.getName(), c.getKind().name(), c.getLogoUrl(),
                        companyVenues.findByCompanyIdOrderByCreatedAtAsc(c.getId()).size())).toList();
    }

    private List<ProfileVenue> venueViews(Long companyId) {
        List<ProfileVenue> out = new ArrayList<>();
        for (var cv : companyVenues.findByCompanyIdOrderByCreatedAtAsc(companyId)) {
            venues.findById(cv.getVenueId()).filter(v -> !v.isCatalogHidden())
                    .ifPresent(v -> out.add(new ProfileVenue(v.getId(), v.getName(), v.getCity(), v.getSports())));
        }
        return out;
    }

    private Post post(CompanyPost p, Company c, boolean canDelete) {
        return new Post(p.getId(), c.getId(), c.getName(), c.getHandle(), c.getLogoUrl(), p.getBody(), p.getCreatedAt(), canDelete);
    }

    private String displayName(String username) {
        return profiles.findUserByUsernameIgnoreCase(username)
                .map(p -> p.getFullName() == null || p.getFullName().isBlank() ? p.getUsername() : p.getFullName().strip())
                .orElse(username);
    }

    private Company byKey(String key) {
        String k = key == null ? "" : key.strip().replaceFirst("^@", "");
        if (k.matches("^[0-9]{1,18}$")) return company(Long.parseLong(k));
        return companies.findByHandleIgnoreCase(k).orElseThrow(this::notFound);
    }

    private Company visibleCompany(Long id) {
        Company c = company(id);
        if (!c.isVerified()) throw notFound();
        return c;
    }

    private Company company(Long id) {
        return companies.findById(id).orElseThrow(this::notFound);
    }

    private CompanyMember requireMember(Long id, String username) {
        return members.findByCompanyIdAndUsernameIgnoreCase(id, username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Não fazes parte desta empresa."));
    }

    private void requireOwner(Long id, String username) {
        if (requireMember(id, username).getRole() != CompanyMember.Role.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só os donos podem fazer isto.");
        }
    }

    private void requireProfile(String username) {
        if (username == null || profiles.findUserByUsernameIgnoreCase(username).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Inicia sessão.");
        }
    }

    private void deleteImage(String url, String folder) {
        if (mediaStorage == null || url == null) return;
        int start = url.indexOf(folder);
        if (start < 0) return;
        try { mediaStorage.delete(url.substring(start)); }
        catch (RuntimeException ex) { log.warn("Company image cleanup failed", ex); }
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Empresa não encontrada.");
    }

    private static String clean(String v, int max) {
        String s = v == null ? "" : v.strip();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }
}
