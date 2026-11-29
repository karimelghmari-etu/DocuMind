package org.example.documind.dao;

import org.example.documind.domain.entity.DocumentChunk;
import org.example.documind.domain.enums.DocumentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocumentChunkRepository extends JpaRepository<DocumentChunk, Long> {

    List<DocumentChunk> findByDocumentId(Long documentId);

    void deleteByDocumentId(Long documentId);

    long countByDocumentId(Long documentId);

    @Query(value = """
        SELECT c.id          AS "chunkId",
               d.id          AS "documentId",
               d.title       AS "documentTitle",
               c.chunk_index AS "chunkIndex",
               c.content     AS "content",
               1 - (c.embedding <=> CAST(:query AS vector)) AS "score"
        FROM document_chunks c
        JOIN documents d ON d.id = c.document_id
        WHERE d.owner_id = :ownerId AND d.status = 'INDEXED'
                AND (CAST(:collectionId AS bigint) IS NULL
                       OR c.document_id IN (SELECT cd.document_id
                                            FROM collection_documents cd
                                            WHERE cd.collection_id = :collectionId))
        ORDER BY c.embedding <=> CAST(:query AS vector)
        LIMIT :limit
        """, nativeQuery = true)
    List<ChunkSearchRow> findNearest(@Param("query") String query,
                                     @Param("ownerId") Long ownerId,
                                     @Param("collectionId") Long collectionId,
                                     @Param("limit") int limit);
}