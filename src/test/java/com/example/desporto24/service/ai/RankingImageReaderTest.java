package com.example.desporto24.service.ai;

import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class RankingImageReaderTest {

    private final RankingImageReader reader =
            new RankingImageReader(mock(ProfileRepository.class), mock(CommunityMemberRepository.class));

    @Test void dormantWithoutKey() {
        assertFalse(reader.available());
    }

    @Test void readsTheTableAndMarksEmptyCellsAsDoubtful() {
        var table = reader.parse("""
                Aqui está: {"columns":["Nome","J","Pontos"],
                 "rows":[["Ferreirinha","5","12"],["Mestre","","9"]],
                 "uncertain":[[0,2],[9,9]],"note":""}""");
        assertEquals(List.of("Nome", "J", "Pontos"), table.columns());
        assertEquals(2, table.rows().size());
        assertTrue(table.uncertain().contains(List.of(0, 2)));
        assertTrue(table.uncertain().contains(List.of(1, 1)), "empty cell is doubtful");
        assertFalse(table.uncertain().contains(List.of(9, 9)), "out of range ignored");
    }

    @Test void neutralisesSpreadsheetFormulas() {
        var table = reader.parse("{\"columns\":[\"Nome\"],\"rows\":[[\"=HYPERLINK(1)\"]],\"uncertain\":[]}");
        assertEquals("'=HYPERLINK(1)", table.rows().get(0).get(0));
    }

    @Test void rejectsAnswersWithoutJson() {
        assertThrows(ResponseStatusException.class, () -> reader.parse("sem tabela"));
    }

    @Test void trustsBytesNotNames() {
        assertEquals("image/png", RankingImageReader.sniff(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13}));
        assertEquals("application/pdf", RankingImageReader.sniff("%PDF-1.7 xxxxx".getBytes()));
        assertNull(RankingImageReader.sniff("<html><body>xx".getBytes()));
    }

    @Test void refusesWhenNotActive() {
        // Without a key the reader refuses before reading anything (after the manager check).
        assertThrows(Exception.class, () -> reader.extract(1L, "x",
                new MockMultipartFile("file", "a.png", "image/png", new byte[20])));
    }
}
