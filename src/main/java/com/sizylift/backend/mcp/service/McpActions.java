package com.sizylift.backend.mcp.service;

import com.sizylift.backend.mcp.repository.ActionRepository;
import com.sizylift.backend.mcp.repository.ActionRepository.Access;
import com.sizylift.backend.publication.dto.ItemStatus;
import com.sizylift.backend.publication.service.AggregateType;
import com.sizylift.backend.publication.service.PayloadReader;
import com.sizylift.backend.sync.dto.SyncPushRequest.Item;
import com.sizylift.backend.sync.service.SyncPushService;
import com.sizylift.backend.web.repository.DiaryReadRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.*;
import java.util.*;

@Service
@Transactional
public class McpActions {
    static final String LIVE = "live";
    static final String FINISH = "preview_finish_live";
    private static final Set<String> PRIVATE = Set.of("note", "measurement", LIVE);
    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final int MAX_BYTES = 512 * 1024;
    private final ActionRepository db;
    private final PayloadReader reader;
    private final DiaryReadRepository diary;
    private final SyncPushService sync;
    private final ObjectMapper json;
    private final Clock clock;

    McpActions(
            ActionRepository db,
            PayloadReader reader,
            DiaryReadRepository diary,
            SyncPushService sync,
            ObjectMapper json,
            Clock clock) {
        this.db = db;
        this.reader = reader;
        this.diary = diary;
        this.sync = sync;
        this.json = json;
        this.clock = clock;
    }

    public Object dashboard(UUID user) {
        return Map.of(
                "access",
                db.access(user, false),
                "actions",
                db.history(user, true),
                "notes",
                db.memory(user, "note", 0),
                "measurements",
                db.memory(user, "measurement", 0),
                "live",
                db.memory(user, LIVE, 0));
    }

    public void configure(UUID user, Access value) {
        db.configure(user, value);
    }

    public void cancel(UUID user, UUID key) {
        db.cancel(user, key);
    }

    public Object forget(UUID user, String kind, UUID target, long revision) {
        if (!PRIVATE.contains(kind) || revision <= 0) throw new IllegalArgumentException();
        var entry = db.entry(user, kind, target).orElseThrow(IllegalArgumentException::new);
        if (entry.revision() != revision || entry.payload() == null)
            throw new IllegalArgumentException();
        return preview(
                user,
                "preview_memory",
                json.createObjectNode()
                        .put("kind", kind)
                        .put("remove", true)
                        .put("id", target.toString())
                        .set("previous", entry.payload()),
                kind,
                target,
                null,
                revision,
                true,
                null);
    }

    public Object memory(UUID user, JsonNode args) {
        var payload = (ObjectNode) args.deepCopy();
        var kind = payload.remove("kind");
        boolean remove = args.path("remove").asBoolean(false);
        UUID id = args.has("id") ? McpDiary.id(args, "id") : UUID.randomUUID();
        long revision = args.path("revision").asLong(0);
        if ((args.has("id") != (revision > 0)) || (remove && revision == 0))
            throw new IllegalArgumentException();
        payload.remove(Set.of("id", "revision", "remove"));
        if (remove) return forget(user, kind.asString(), id, revision);
        if (payload.size() < 2 || kind.asString().equals("note") && !payload.has("text"))
            throw new IllegalArgumentException();
        return preview(
                user, "preview_memory", args, kind.asString(), id, null, revision, remove, payload);
    }

    /** {@code owner} — подопечный, если тренер правит его данные, иначе {@code null}. */
    public Object preview(
            UUID user,
            String operation,
            JsonNode details,
            String type,
            UUID target,
            UUID owner,
            long revision,
            boolean remove,
            JsonNode payload) {
        var key = UUID.randomUUID();
        var now = clock.instant();
        return stage(
                user,
                key,
                operation,
                details,
                new Item(type, target, owner, revision, now, "mcp-" + key, 1, 1, remove, payload));
    }

    public Object stage(UUID user, UUID key, String name, JsonNode details, Item item) {
        var access = db.access(user, true);
        if (!access.enabled()
                || !access.writable()
                || json.writeValueAsBytes(item).length > MAX_BYTES
                || json.writeValueAsBytes(details).length > 85000)
            throw new IllegalArgumentException();
        var expires = clock.instant().plus(LIFETIME);
        db.stage(user, key, name, expires, details, item);
        return Map.of(
                "previewId",
                key,
                "expires",
                expires,
                "action",
                name,
                "details",
                details,
                "saved",
                false,
                "confirmInSizy",
                access.requireApproval() || item.deleted(),
                "target",
                item.id());
    }

    public Object undo(UUID user, UUID key) {
        db.access(user, true);
        var action = db.find(user, key);
        if (!"saved".equals(action.state()) || FINISH.equals(action.operation()))
            throw new IllegalArgumentException();
        var original = action.item();
        var old = action.previous();
        var details =
                json.createObjectNode()
                        .put("actionId", key.toString())
                        .put("kind", original.type())
                        .put("id", original.id().toString())
                        .put("remove", old == null);
        if (original.ownerId() != null)
            details.put(McpCoach.ATHLETE_ID, original.ownerId().toString());
        if (old != null) {
            if (!PRIVATE.contains(original.type()))
                ((ObjectNode) old).put("updatedAt", clock.instant().toString());
            details.put("restorePreviousVersion", true);
        }
        return preview(
                user,
                "preview_undo",
                details,
                original.type(),
                original.id(),
                original.ownerId(),
                action.revision(),
                old == null,
                old);
    }

    public Object apply(UUID user, UUID key, boolean inApp) {
        var access = db.access(user, true);
        if (!access.enabled() || !access.writable()) throw new IllegalArgumentException();
        var draft = db.find(user, key);
        if (!"pending".equals(draft.state()) || !draft.expires().isAfter(clock.instant()))
            throw new IllegalArgumentException();
        if (!inApp && (access.requireApproval() || draft.item().deleted()))
            return Map.of(
                    "saved",
                    false,
                    "message",
                    "Подтвердите в Sizy Lift → Настройки → ChatGPT",
                    "previewId",
                    key);
        var item = draft.item();

        if (AggregateType.WORKOUT.equals(item.type())
                && item.baseRevision() == 0
                && item.payload().hasNonNull("plannedWorkoutId")
                && diary.skipTarget(user, McpDiary.id(item.payload(), "plannedWorkoutId"))
                        .filter(t -> !t.skipped())
                        .isEmpty()) throw new IllegalArgumentException();
        if (FINISH.equals(draft.operation())) {
            long version = draft.details().get("revision").asLong();
            db.save(
                    user,
                    new Item(
                            LIVE,
                            item.id(),
                            null,
                            version,
                            clock.instant(),
                            "mcp-live",
                            1,
                            1,
                            true,
                            null));
        }
        if (PRIVATE.contains(item.type())) {
            var previous = db.entry(user, item.type(), item.id()).orElse(null);
            if ((previous == null ? 0 : previous.revision()) != item.baseRevision())
                throw new IllegalArgumentException();
            var revision = db.save(user, item);
            db.commit(user, key, revision, previous == null ? null : previous.payload());
            return Map.of("saved", true, "revision", revision, "id", item.id());
        }
        return saveSynced(user, key, item, draft.operation());
    }

    private Object saveSynced(UUID user, UUID key, Item item, String operation) {
        if (AggregateType.WORKOUT_RESCHEDULE.equals(item.type())
                && !"preview_undo".equals(operation)
                && diary.skipTarget(user, item.id())
                        .filter(
                                t ->
                                        !t.skipped()
                                                && Objects.equals(
                                                        t.programId(),
                                                        item.payload().hasNonNull("programId")
                                                                ? McpDiary.id(
                                                                        item.payload(), "programId")
                                                                : null))
                        .isEmpty()) throw new IllegalArgumentException();
        var owner = item.ownerId() == null ? user : item.ownerId();
        JsonNode old =
                item.baseRevision() == 0
                        ? null
                        : reader.read(owner, item.type(), item.id())
                                .map(p -> (JsonNode) json.valueToTree(p))
                                .orElse(null);
        var result = sync.pushIfUnchanged(user, item);
        if (result.status() != ItemStatus.ACCEPTED) throw new IllegalArgumentException();
        db.commit(user, key, result.revision(), old);
        return result;
    }
}
