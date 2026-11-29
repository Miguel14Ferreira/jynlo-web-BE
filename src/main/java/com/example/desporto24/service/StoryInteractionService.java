package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.dto.social.StoryResponse;
import com.example.desporto24.model.social.SocialStoryAnswer;
import com.example.desporto24.model.social.SocialStoryVote;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.SocialStoryAnswerRepository;
import com.example.desporto24.repository.social.SocialStoryVoteRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

/**
 * Poll votes and question answers on Story stickers. Anyone who can see the Story can vote or answer;
 * vote totals are shown to everyone after voting, answers only to the author.
 */
@Service
@RequiredArgsConstructor
public class StoryInteractionService {
    public static final int MAX_ANSWERS_PER_VIEWER = 5;

    public record PollResult(int index, long[] counts, Integer myVote) {}
    public record Answer(int index, String username, String displayName, String text, Instant createdAt) {}
    public record Results(List<PollResult> polls, List<Integer> answered, List<Answer> answers, boolean author) {}

    private final SocialStoryService stories;
    private final ProfileRepository profiles;
    private final SocialStoryVoteRepository votes;
    private final SocialStoryAnswerRepository answers;

    @Transactional(readOnly = true)
    public Results results(Long storyId, String username) {
        StoryResponse story = stories.view(storyId, username); // access check
        Profile actor = actor(username);
        boolean author = story.authorUsername().equalsIgnoreCase(actor.getUsername());
        List<PollResult> polls = new ArrayList<>();
        List<Integer> answered = new ArrayList<>();
        List<SocialStoryVote> all = votes.findByStoryId(storyId);
        for (int i = 0; i < StoryStickers.MAX; i++) {
            JsonNode sticker = StoryStickers.at(story.stickers(), i);
            if (sticker == null) break;
            String type = sticker.path("type").asText();
            if ("POLL".equals(type)) {
                final int index = i;
                long[] counts = new long[2];
                Integer mine = null;
                for (SocialStoryVote v : all) {
                    if (v.getStickerIndex() != index || v.getOptionIndex() < 0 || v.getOptionIndex() > 1) continue;
                    counts[v.getOptionIndex()]++;
                    if (v.getProfileId().equals(actor.getId())) mine = v.getOptionIndex();
                }
                polls.add(new PollResult(index, counts, mine));
            } else if ("QUESTION".equals(type)
                    && answers.countByStoryIdAndStickerIndexAndProfileId(storyId, i, actor.getId()) > 0) {
                answered.add(i);
            }
        }
        List<Answer> list = List.of();
        if (author) {
            List<SocialStoryAnswer> rows = answers.findTop100ByStoryIdOrderByCreatedAtDesc(storyId);
            Map<Long, Profile> people = new HashMap<>();
            profiles.findAllById(rows.stream().map(SocialStoryAnswer::getProfileId).distinct().toList())
                    .forEach(p -> people.put(p.getId(), p));
            list = rows.stream().filter(r -> people.containsKey(r.getProfileId())).map(r -> {
                Profile p = people.get(r.getProfileId());
                String name = p.getNickname() != null && !p.getNickname().isBlank() ? p.getNickname()
                        : p.getFullName() != null && !p.getFullName().isBlank() ? p.getFullName() : p.getUsername();
                return new Answer(r.getStickerIndex(), p.getUsername(), name, r.getContent(), r.getCreatedAt());
            }).toList();
        }
        return new Results(polls, answered, list, author);
    }

    @Transactional
    public Results vote(Long storyId, int index, String username, int option) {
        StoryResponse story = stories.view(storyId, username);
        JsonNode sticker = StoryStickers.at(story.stickers(), index);
        if (sticker == null || !"POLL".equals(sticker.path("type").asText()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sondagem não encontrada");
        if (option < 0 || option > 1) throw new IllegalArgumentException("Opção inválida");
        Profile actor = actor(username);
        SocialStoryVote vote = votes.findByStoryIdAndStickerIndexAndProfileId(storyId, index, actor.getId())
                .orElseGet(SocialStoryVote::new);
        vote.setStoryId(storyId);
        vote.setStickerIndex(index);
        vote.setProfileId(actor.getId());
        vote.setOptionIndex(option);
        vote.setCreatedAt(Instant.now());
        votes.save(vote);
        return results(storyId, username);
    }

    @Transactional
    public Results answer(Long storyId, int index, String username, String text) {
        StoryResponse story = stories.view(storyId, username);
        JsonNode sticker = StoryStickers.at(story.stickers(), index);
        if (sticker == null || !"QUESTION".equals(sticker.path("type").asText()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pergunta não encontrada");
        Profile actor = actor(username);
        if (story.authorUsername().equalsIgnoreCase(actor.getUsername()))
            throw new IllegalArgumentException("Não podes responder à tua própria pergunta");
        String clean = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty() || clean.length() > 200 || clean.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("A resposta pode ter até 200 caracteres");
        if (answers.countByStoryIdAndStickerIndexAndProfileId(storyId, index, actor.getId()) >= MAX_ANSWERS_PER_VIEWER)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Já respondeste várias vezes a esta pergunta");
        SocialStoryAnswer row = new SocialStoryAnswer();
        row.setStoryId(storyId);
        row.setStickerIndex(index);
        row.setProfileId(actor.getId());
        row.setContent(clean);
        row.setCreatedAt(Instant.now());
        answers.save(row);
        return results(storyId, username);
    }

    private Profile actor(String username) {
        return profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required"));
    }
}
