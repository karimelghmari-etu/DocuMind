-- HNSW is approximate and filters after searching. Every DocuMind search is filtered
-- (one user, indexed documents, maybe one collection), so it could silently drop results.
-- Without it, Postgres filters first and compares distances exactly.
DROP INDEX idx_document_chunks_embedding;