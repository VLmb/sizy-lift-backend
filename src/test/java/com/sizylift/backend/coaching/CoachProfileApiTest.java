package com.sizylift.backend.coaching;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.sizylift.backend.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Профиль тренера (docs/coaching.md): кто что видит, фото, контакты. */
@SpringBootTest
@AutoConfigureMockMvc
class CoachProfileApiTest extends PostgresIntegrationTest {

    private static final String ISSUER = "http://keycloak.test/realms/sizylift";
    private static final String PROFILE = "/api/v2/coaching/profile";
    private static final String PHOTOS = PROFILE + "/photos";
    private static final String CONTACTS = """
            {"telegram":"https://t.me/kravtsov_sila","phone":"+7 900 123-45-67","email":"coach@example.com"}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    private String coach;
    private String athlete;

    @BeforeEach
    void newUsers() throws Exception {
        coach = UUID.randomUUID().toString();
        athlete = UUID.randomUUID().toString();
        call(coach, put("/api/v2/coaching/coach-mode").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isOk());
    }

    @Test
    void onlyACoachFillsInTheProfile() throws Exception {
        mvc.perform(get(PROFILE)).andExpect(status().isUnauthorized());
        save(athlete, "Не тренер", "{}", List.of()).andExpect(status().isForbidden());
        upload(athlete, jpeg(16)).andExpect(status().isForbidden());

        var empty = body(call(coach, get(PROFILE)).andExpect(status().isOk()));
        assertThat(empty.get("about").isNull()).isTrue();
        assertThat(empty.get("photoIds")).isEmpty();
        assertThat(overview(coach).get("profile").isNull()).isTrue();
    }

    @Test
    void athleteSeesTheWholeProfileUntilTheLinkEnds() throws Exception {
        var main = photo(coach, 20);
        var second = photo(coach, 30);
        var linkId = accept(invite());
        assertThat(overview(athlete).get("coach").get("counterpartProfile").isNull()).isTrue();

        save(coach, "  Тренирую с 2017 года  ", CONTACTS, List.of(main, second)).andExpect(status().isOk());

        var profile = overview(athlete).get("coach").get("counterpartProfile");
        assertThat(profile.get("about").asString()).isEqualTo("Тренирую с 2017 года");
        assertThat(profile.get("contacts").get("telegram").asString()).isEqualTo("kravtsov_sila");
        assertThat(profile.get("contacts").get("phone").asString()).isEqualTo("+7 900 123-45-67");
        assertThat(profile.get("contacts").get("email").asString()).isEqualTo("coach@example.com");
        assertThat(texts(profile.get("photoIds"))).containsExactly(main, second);
        call(athlete, get(photoPath(main))).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        // Тренеру профиль в связи с подопечным не приходит: это профиль тренера, а не спортсмена.
        assertThat(overview(coach).get("athletes").get(0).get("counterpartProfile").isNull()).isTrue();
        assertThat(texts(overview(coach).get("profile").get("photoIds"))).containsExactly(main, second);

        call(athlete, delete("/api/v2/coaching/links/" + linkId)).andExpect(status().isNoContent());

        call(athlete, get(photoPath(main))).andExpect(status().isNotFound());
        call(coach, get(photoPath(main))).andExpect(status().isOk());
        call(UUID.randomUUID().toString(), get(photoPath(main))).andExpect(status().isNotFound());
        mvc.perform(get(photoPath(main))).andExpect(status().isUnauthorized());
    }

    @Test
    void invitedPersonSeesPhotosAndTextButNoContacts() throws Exception {
        var placed = photo(coach, 20);
        save(coach, "О себе", CONTACTS, List.of(placed)).andExpect(status().isOk());
        var draft = photo(coach, 30);
        var token = invite();
        var photos = "/api/v2/coaching/invites/" + token + "/photos/";

        var open = body(mvc.perform(get("/api/v2/coaching/invites/" + token + "/public"))
                .andExpect(status().isOk()));
        var signedIn = body(call(athlete, get("/api/v2/coaching/invites/" + token)).andExpect(status().isOk()));
        for (var preview : List.of(open, signedIn)) {
            assertThat(preview.get("coachProfile").get("about").asString()).isEqualTo("О себе");
            assertThat(texts(preview.get("coachProfile").get("photoIds"))).containsExactly(placed);
            assertThat(preview.toString()).doesNotContain("kravtsov_sila", "900", "coach@example.com");
        }
        mvc.perform(get(photos + placed)).andExpect(status().isOk());
        mvc.perform(get(photos + draft)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v2/coaching/invites/AAAAAAAAAAAAAAAAAAAAAA/photos/" + placed))
                .andExpect(status().isNotFound());

        accept(token);

        mvc.perform(get(photos + placed)).andExpect(status().isGone());
    }

    @Test
    void contactsAloneLeaveTheInviteWithoutAProfile() throws Exception {
        save(coach, null, CONTACTS, List.of()).andExpect(status().isOk());

        var open = body(mvc.perform(get("/api/v2/coaching/invites/" + invite() + "/public"))
                .andExpect(status().isOk()));

        assertThat(open.get("coachProfile").isNull()).isTrue();
    }

    @Test
    void savingReordersAndDeletesPhotos() throws Exception {
        var first = photo(coach, 20);
        var second = photo(coach, 30);
        var third = photo(coach, 40);
        save(coach, null, "{}", List.of(first, second, third)).andExpect(status().isOk());

        var saved = body(save(coach, null, "{}", List.of(third, first)).andExpect(status().isOk()));

        assertThat(texts(saved.get("photoIds"))).containsExactly(third, first);
        call(coach, get(photoPath(second))).andExpect(status().isNotFound());
        assertThat(photoCount()).isEqualTo(2);

        save(coach, "  ", "{}", List.of()).andExpect(status().isOk());
        assertThat(photoCount()).isZero();
        assertThat(overview(coach).get("profile").isNull()).isTrue();
    }

    @Test
    void foreignOrExtraPhotosAreRefusedAndNothingChanges() throws Exception {
        var own = photo(coach, 20);
        save(coach, "Было", "{}", List.of(own)).andExpect(status().isOk());
        call(athlete, put("/api/v2/coaching/coach-mode").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isOk());
        var foreign = photo(athlete, 20);

        save(coach, "Стало", "{}", List.of(foreign)).andExpect(status().isBadRequest());
        save(coach, "Стало", "{}", java.util.stream.Stream.generate(() -> UUID.randomUUID().toString()).limit(7)
                .toList()).andExpect(status().isBadRequest());

        var profile = body(call(coach, get(PROFILE)).andExpect(status().isOk()));
        assertThat(profile.get("about").asString()).isEqualTo("Было");
        assertThat(texts(profile.get("photoIds"))).containsExactly(own);
    }

    @Test
    void unsavedUploadsDoNotPileUp() throws Exception {
        for (var i = 0; i < 9; i++) {
            photo(coach, 20 + i);
        }
        assertThat(photoCount()).isEqualTo(6);
    }

    @Test
    void wrongContactsAndFilesAreRefused() throws Exception {
        for (var contacts : List.of("{\"telegram\":\"https://evil.example/x\"}", "{\"telegram\":\"ab\"}",
                "{\"phone\":\"12345\"}", "{\"phone\":\"javascript:1234567890\"}", "{\"email\":\"не почта\"}",
                "{\"email\":\"a@example.com?bcc=b@example.com\"}")) {
            save(coach, null, contacts, List.of()).andExpect(status().isBadRequest());
        }
        save(coach, "я".repeat(601), "{}", List.of()).andExpect(status().isBadRequest());
        upload(coach, "not a photo".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .andExpect(status().isUnsupportedMediaType());
        upload(coach, new byte[2 * 1024 * 1024 + 1]).andExpect(status().isContentTooLarge());
    }

    private ResultActions save(String subject, String about, String contacts, List<String> photoIds)
            throws Exception {
        var request = json.createObjectNode().put("about", about);
        request.set("contacts", json.readTree(contacts));
        var ids = request.putArray("photoIds");
        photoIds.forEach(ids::add);
        return call(subject, put(PROFILE).contentType(MediaType.APPLICATION_JSON).content(request.toString()));
    }

    private ResultActions upload(String subject, byte[] bytes) throws Exception {
        return call(subject, post(PHOTOS).contentType(MediaType.IMAGE_JPEG).content(bytes));
    }

    private String photo(String subject, int width) throws Exception {
        return body(upload(subject, jpeg(width)).andExpect(status().isCreated())).get("id").asString();
    }

    private static String photoPath(String id) {
        return "/api/v2/coaching/photos/" + id;
    }

    private int photoCount() throws Exception {
        return jdbc.queryForObject("""
                SELECT count(*) FROM sizylift.coach_photo p JOIN sizylift.user_account a ON a.id = p.user_id
                WHERE a.subject = ?
                """, Integer.class, coach);
    }

    private String invite() throws Exception {
        return body(call(coach, post("/api/v2/coaching/invites")).andExpect(status().isCreated()))
                .get("token").asString();
    }

    private String accept(String token) throws Exception {
        return body(call(athlete, post("/api/v2/coaching/invites/" + token + "/accept"))
                .andExpect(status().isOk())).get("id").asString();
    }

    private JsonNode overview(String subject) throws Exception {
        return body(call(subject, get("/api/v2/coaching")).andExpect(status().isOk()));
    }

    private ResultActions call(String subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(jwt().jwt(token -> token.issuer(ISSUER).subject(subject))));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static List<String> texts(JsonNode array) {
        var values = new ArrayList<String>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }

    private static byte[] jpeg(int width) throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 10, BufferedImage.TYPE_INT_RGB), "jpeg", buffer);
        return buffer.toByteArray();
    }
}
