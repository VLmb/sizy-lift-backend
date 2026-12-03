package com.sizylift.backend.standards;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.standards.controller.PowerliftingStandardsController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PowerliftingStandardsApiTest extends PostgresIntegrationTest {
    private static final String PATH = PowerliftingStandardsController.PATH;

    @Autowired MockMvc mvc;

    @Test
    void anonymousReadsStandardsWithCodesAndCacheHeaders() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2026.12.2\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("public")))
                .andExpect(jsonPath("$.version").value("2026.12.2"))
                .andExpect(jsonPath("$.federations[0].id").value("fpr"))
                .andExpect(jsonPath("$.federations[0].validTo").value("2029-12-31"))
                .andExpect(jsonPath("$.federations[1].validTo").doesNotExist())
                .andExpect(jsonPath("$.tables[0].discipline").value("powerlifting"))
                .andExpect(jsonPath("$.tables[0].sex").value("male"))
                .andExpect(jsonPath("$.tables[0].equipment").value("raw"))
                .andExpect(jsonPath("$.tables[0].doping").value("tested"))
                .andExpect(jsonPath("$.tables[0].rows[0].values[0]").doesNotExist())
                .andExpect(jsonPath("$.tables[0].rows[0].doubtful").doesNotExist())
                .andExpect(jsonPath("$.tables[0].rows[0].values[2]").value(340));
    }

    @Test
    void sameVersionAnswersNotModified() throws Exception {
        mvc.perform(get(PATH).header(HttpHeaders.IF_NONE_MATCH, "\"2026.12.2\""))
                .andExpect(status().isNotModified());
    }

    @Test
    void onlyReadingIsPublic() throws Exception {
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
    }
}
