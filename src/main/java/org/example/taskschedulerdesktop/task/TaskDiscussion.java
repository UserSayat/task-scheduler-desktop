package org.example.taskschedulerdesktop.task;

import com.fasterxml.jackson.core.type.TypeReference;
import javafx.application.Platform;
import org.example.taskschedulerdesktop.session.Session;
import org.example.taskschedulerdesktop.shared.api.ApiClient;
import org.example.taskschedulerdesktop.shared.api.ApiException;
import org.example.taskschedulerdesktop.shared.database.Jdbc;
import org.example.taskschedulerdesktop.shared.database.UnitOfWork;
import org.example.taskschedulerdesktop.sync.SyncStep;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.stream.Collectors;

/** Локальное обсуждение и отдельная очередь отправки комментариев. */
public final class TaskDiscussion implements SyncStep {

    public static final int MAX_LENGTH = 4000;

    public enum State { PENDING, PUBLISHED, REJECTED }

    public record Comment(UUID id, UUID authorId, String authorName, String text, Instant createdAt) {}
    public record Entry(UUID taskId, Comment comment, State state) {}
    public record Snapshot(boolean available, List<Entry> entries, UUID viewerId) {}

    public interface Server {
        Comment publish(UUID taskId, UUID id, String text);
        List<Comment> list(UUID taskId);
        default void delete(UUID taskId, UUID id) {
            throw new UnsupportedOperationException();
        }
    }

    private record Create(UUID id, String text) {}
    private record Watch(UUID taskId, UUID userId, Runnable changed) {}

    private final Server server;
    private final UnitOfWork uow;
    private final Session session;
    private final Runnable requestSync;
    private volatile Watch watch;

    public TaskDiscussion(Server server, UnitOfWork uow, Session session, Runnable requestSync) {
        this.server = server;
        this.uow = uow;
        this.session = session;
        this.requestSync = requestSync;
    }

    public static Server http(ApiClient api) {
        return new Server() {
            @Override
            public Comment publish(UUID taskId, UUID id, String text) {
                return api.post(path(taskId), new Create(id, text), new TypeReference<>() {});
            }

            @Override
            public List<Comment> list(UUID taskId) {
                return api.get(path(taskId), new TypeReference<>() {});
            }

            @Override
            public void delete(UUID taskId, UUID id) {
                api.delete(path(taskId) + "/" + id);
            }
        };
    }

    public void watch(UUID taskId, Runnable changed) {
        watch = new Watch(taskId, session.getCurrentUserId(), changed);
        requestSync.run();
    }

    public void unwatch(Runnable changed) {
        Watch active = watch;
        if (active != null && active.changed() == changed) {
            watch = null;
        }
    }

    public Snapshot read(UUID taskId) {
        UUID userId = session.getCurrentUserId();
        return uow.read(() -> available(taskId)
                ? new Snapshot(true, entries("""
                    WHERE viewer_id = ? AND task_id = ? AND NOT pending_delete
                    ORDER BY created_at, id
                    """, userId, taskId), userId)
                : new Snapshot(false, List.of(), userId));
    }

    public void enqueue(UUID taskId, String text) {
        String clean = text.strip();
        if (clean.isEmpty() || clean.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Недопустимая длина комментария");
        }
        UUID userId = session.getCurrentUserId();
        uow.inTransaction(() -> {
            if (!available(taskId)) {
                throw new IllegalStateException("Обсуждение задачи недоступно");
            }
            save(userId, taskId, new Comment(UUID.randomUUID(), userId, null, clean, Instant.now()), State.PENDING);
        });
        requestSync.run();
    }

    @Override
    public void run() {
        UUID userId = session.getCurrentUserId();
        try {
            List<Entry> pending = uow.read(() -> entries("""
                    WHERE viewer_id = ? AND state = 'PENDING' AND NOT pending_delete
                    ORDER BY created_at, id
                    """, userId, null));
            for (Entry entry : pending) {
                if (!isCurrent(userId)) {
                    return;
                }
                send(userId, entry);
            }
            for (Entry entry : uow.read(() -> entries("WHERE viewer_id = ? AND pending_delete", userId, null))) {
                if (!isCurrent(userId)) {
                    return;
                }
                deleteFromServer(userId, entry);
            }
            Watch active = watch;
            if (active != null && active.userId().equals(userId) && isCurrent(userId)
                    && uow.read(() -> available(active.taskId()))) {
                refresh(userId, active.taskId());
            }
        } finally {
            Watch active = watch;
            if (active != null && active.userId().equals(userId)) {
                Platform.runLater(() -> {
                    if (watch == active && isCurrent(userId)) {
                        active.changed().run();
                    }
                });
            }
        }
    }

    public void enqueueDelete(UUID taskId, UUID id) {
        UUID userId = session.getCurrentUserId();
        uow.inTransaction(() -> {
            try (PreparedStatement statement = uow.connection().prepareStatement("""
                    UPDATE task_comments SET pending_delete = TRUE
                    WHERE viewer_id = ? AND task_id = ? AND id = ? AND author_id = ?
                    """)) {
                statement.setObject(1, userId);
                statement.setObject(2, taskId);
                statement.setObject(3, id);
                statement.setObject(4, userId);
                statement.executeUpdate();
            }
        });
        requestSync.run();
    }

    private void deleteFromServer(UUID userId, Entry entry) {
        UUID id = entry.comment().id();
        try {
            server.delete(entry.taskId(), id);
        } catch (ApiException e) {
            if (!isUnavailable(e)) {
                throw e;
            }
        }
        uow.inTransaction(() -> removeLocal(userId, entry.taskId(), id, "pending_delete"));
    }

    private void removeLocal(UUID userId, UUID taskId, UUID id, String condition) throws SQLException {
        try (PreparedStatement statement = uow.connection().prepareStatement(
                "DELETE FROM task_comments WHERE viewer_id = ? AND task_id = ? AND id = ? AND " + condition)) {
            statement.setObject(1, userId);
            statement.setObject(2, taskId);
            statement.setObject(3, id);
            statement.executeUpdate();
        }
    }

    private void send(UUID userId, Entry entry) {
        Comment pending = entry.comment();
        UUID taskId = entry.taskId();
        if (!uow.read(() -> available(taskId))) {
            reject(userId, taskId, false);
            return;
        }
        try {
            Comment published = server.publish(taskId, pending.id(), pending.text());
            if (isCurrent(userId)) {
                uow.inTransaction(() -> {
                    if (available(taskId)) {
                        save(userId, taskId, published, State.PUBLISHED);
                    }
                });
            }
        } catch (ApiException e) {
            if (isUnavailable(e)) {
                reject(userId, taskId, true);
            } else if (e.status() == 400 || e.status() == 409 || e.status() == 422) {
                uow.inTransaction(() -> save(userId, taskId, pending, State.REJECTED));
            } else {
                throw e;
            }
        }
    }

    private void refresh(UUID userId, UUID taskId) {
        try {
            List<Comment> published = server.list(taskId);
            if (isCurrent(userId)) {
                uow.inTransaction(() -> {
                    if (available(taskId)) {
                        Set<UUID> publishedIds = published.stream().map(Comment::id).collect(Collectors.toSet());
                        for (Entry cached : entries("""
                                WHERE viewer_id = ? AND task_id = ? AND state = 'PUBLISHED' AND NOT pending_delete
                                """, userId, taskId)) {
                            if (!publishedIds.contains(cached.comment().id())) {
                                removeLocal(userId, taskId, cached.comment().id(), "NOT pending_delete AND state = 'PUBLISHED'");
                            }
                        }
                        for (Comment comment : published) {
                            save(userId, taskId, comment, State.PUBLISHED);
                        }
                    }
                });
            }
        } catch (ApiException e) {
            if (!isUnavailable(e)) {
                throw e;
            }
            reject(userId, taskId, true);
        }
    }

    private void reject(UUID userId, UUID taskId, boolean clearCache) {
        if (!isCurrent(userId)) {
            return;
        }
        uow.inTransaction(() -> {
            try (PreparedStatement statement = uow.connection().prepareStatement("""
                    UPDATE task_comments SET state = 'REJECTED'
                    WHERE viewer_id = ? AND task_id = ? AND state = 'PENDING'
                    """)) {
                statement.setObject(1, userId);
                statement.setObject(2, taskId);
                statement.executeUpdate();
            }
            if (clearCache) {
                try (PreparedStatement statement = uow.connection().prepareStatement("""
                        DELETE FROM task_comments WHERE viewer_id = ? AND task_id = ? AND state = 'PUBLISHED'
                        """)) {
                    statement.setObject(1, userId);
                    statement.setObject(2, taskId);
                    statement.executeUpdate();
                }
            }
        });
    }

    private boolean available(UUID taskId) throws SQLException {
        try (PreparedStatement statement = uow.connection().prepareStatement("""
                SELECT 1 FROM tasks t JOIN projects p ON p.id = t.project_id
                WHERE t.id = ? AND t.deleted_at IS NULL AND p.deleted_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM sync_log s WHERE s.entity_type = 'TASK'
                                  AND s.entity_id = t.id AND s.operation = 'CREATE' AND s.synced = FALSE)
                """)) {
            statement.setObject(1, taskId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private List<Entry> entries(String filter, UUID userId, UUID taskId) throws SQLException {
        try (PreparedStatement statement = uow.connection().prepareStatement(
                "SELECT * FROM task_comments " + filter)) {
            statement.setObject(1, userId);
            if (taskId != null) {
                statement.setObject(2, taskId);
            }
            try (ResultSet result = statement.executeQuery()) {
                List<Entry> entries = new ArrayList<>();
                while (result.next()) {
                    Comment comment = new Comment(Jdbc.getUuid(result, "id"), Jdbc.getUuid(result, "author_id"),
                            result.getString("author_name"), result.getString("comment_text"),
                            Jdbc.getInstant(result, "created_at"));
                    entries.add(new Entry(Jdbc.getUuid(result, "task_id"), comment,
                            State.valueOf(result.getString("state"))));
                }
                return entries;
            }
        }
    }

    private void save(UUID userId, UUID taskId, Comment comment, State state) throws SQLException {
        try (PreparedStatement statement = uow.connection().prepareStatement("""
                MERGE INTO task_comments
                    (id, viewer_id, task_id, author_id, author_name, comment_text, created_at, state)
                KEY (viewer_id, id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setObject(1, comment.id());
            statement.setObject(2, userId);
            statement.setObject(3, taskId);
            statement.setObject(4, comment.authorId());
            statement.setString(5, comment.authorName());
            statement.setString(6, comment.text());
            Jdbc.setInstant(statement, 7, comment.createdAt());
            statement.setString(8, state.name());
            statement.executeUpdate();
        }
    }

    private boolean isCurrent(UUID userId) {
        return session.isSignedIn() && userId.equals(session.getCurrentUserId());
    }

    private static boolean isUnavailable(ApiException error) {
        return error.status() == 404 || error.status() == 403 && error.is("FORBIDDEN");
    }

    private static String path(UUID taskId) {
        return "/tasks/" + taskId + "/comments";
    }
}
