package com.patchpilot.store;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.patchpilot.PilotException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public DocumentStore(final JdbcTemplate jdbc, final ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void insert(final String id, final String kind, final Object value) {
        jdbc.update("INSERT INTO documents(id, kind, payload, updated_at) VALUES (?, ?, ?, ?)",
                kind + ":" + id, kind, json(value), Instant.now().toString());
    }

    public void update(final String id, final String kind, final Object value) {
        if (jdbc.update("UPDATE documents SET payload=?, updated_at=? WHERE id=?",
                json(value), Instant.now().toString(), kind + ":" + id) != 1) {
            throw new PilotException("Stored resource was not found.", 404);
        }
    }

    public <T> T get(final String id, final String kind, final Class<T> type) {
        final List<T> values = jdbc.query("SELECT payload FROM documents WHERE id=? AND kind=?",
                (row, index) -> read(row.getString(1), type), kind + ":" + id, kind);
        if (values.isEmpty()) {
            throw new PilotException("Requested resource was not found.", 404);
        }
        return values.getFirst();
    }

    public <T> List<T> list(final String kind, final Class<T> type) {
        return jdbc.query("SELECT payload FROM documents WHERE kind=? ORDER BY updated_at DESC LIMIT 200",
                (row, index) -> read(row.getString(1), type), kind);
    }

    public String json(final Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize application data.", exception);
        }
    }

    public <T> List<T> pageById(final String kind, final Class<T> type, final int offset) {
        return jdbc.query("SELECT payload FROM documents WHERE kind=? ORDER BY id LIMIT 200 OFFSET ?",
                (row, index) -> read(row.getString(1), type), kind, offset);
    }

    private <T> T read(final String value, final Class<T> type) {
        try {
            return mapper.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored data is invalid.", exception);
        }
    }
}
