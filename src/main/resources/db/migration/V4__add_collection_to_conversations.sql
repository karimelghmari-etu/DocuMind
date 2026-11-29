-- A conversation can be limited to one collection. NULL means "all my documents".
ALTER TABLE conversations
    ADD COLUMN collection_id bigint;

ALTER TABLE conversations
    ADD CONSTRAINT fk_conversations_collection
        FOREIGN KEY (collection_id) REFERENCES collections (id) ON DELETE SET NULL;

CREATE INDEX idx_conversations_collection_id ON conversations (collection_id);