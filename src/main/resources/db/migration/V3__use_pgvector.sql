-- Adds the vector type and its operators to this database.
CREATE EXTENSION IF NOT EXISTS vector;

-- Today embeddings are text like "0.12,-0.03,...". Wrapping it in [ ] gives
-- pgvector's text format, so existing rows convert in place: no re-upload needed.
ALTER TABLE document_chunks
ALTER COLUMN embedding TYPE vector(384)
    USING ('[' || embedding || ']')::vector;

-- Index for "nearest by cosine distance", the order used by the search query.
CREATE INDEX idx_document_chunks_embedding
    ON document_chunks USING hnsw (embedding vector_cosine_ops);