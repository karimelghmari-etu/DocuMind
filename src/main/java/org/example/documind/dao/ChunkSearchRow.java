package org.example.documind.dao;

public interface ChunkSearchRow {
    Long getChunkId();
    Long getDocumentId();
    String getDocumentTitle();
    Integer getChunkIndex();
    String getContent();
    Double getScore();
}