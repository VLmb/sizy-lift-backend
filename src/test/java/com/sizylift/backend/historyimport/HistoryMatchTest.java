package com.sizylift.backend.historyimport;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.sizylift.backend.historyimport.config.HistoryImportProperties;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.MatchRequest;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.Source;
import com.sizylift.backend.historyimport.model.HistoryImportModel;
import com.sizylift.backend.historyimport.repository.HistoryImportRepository;
import com.sizylift.backend.historyimport.repository.HistoryImportRepository.Exercise;
import com.sizylift.backend.historyimport.service.HistoryImportFailure;
import com.sizylift.backend.historyimport.service.HistoryImportService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HistoryMatchTest {
    @Test
    void keepsAlternativesAndRejectsDuplicateIndexesOrTruncatedReplies() {
        var model = mock(HistoryImportModel.class);
        var repo = mock(HistoryImportRepository.class);
        var user = UUID.randomUUID();
        var service = new HistoryImportService(model, repo, mock(HistoryImportProperties.class),
                new ObjectMapper(), Clock.systemUTC());
        when(model.available()).thenReturn(true);
        when(repo.consume(any(), any(), anyInt())).thenReturn(true);
        when(repo.catalog()).thenReturn(List.of(new Exercise("bench", "Жим лёжа", "weight_reps"),
                new Exercise("press", "Жим стоя", "weight_reps")));
        var request = new MatchRequest(List.of(new Source("Жим", "weight_reps"), new Source("ЖЛ", "weight_reps")));
        var answer = """
                {"matches":[{"source":1,"status":"equivalent","candidates":[0]},
                            {"source":0,"status":"ambiguous","candidates":[1,0]}]}
                """;
        when(model.complete(anyString(), anyString())).thenReturn(
                new HistoryImportModel.Reply(answer, false, 10, 10),
                new HistoryImportModel.Reply(answer.replace("\"source\":1", "\"source\":0"), false, 10, 10),
                new HistoryImportModel.Reply(answer, true, 10, 10));
        var matches = service.matches(user, request).matches();
        assertThat(matches.getFirst().source()).isOne();
        assertThat(matches.getLast().candidates()).containsExactly("press", "bench");
        assertThatThrownBy(() -> service.matches(user, request)).isInstanceOf(HistoryImportFailure.class);
        assertThatThrownBy(() -> service.matches(user, request)).isInstanceOf(HistoryImportFailure.class);
    }
}
