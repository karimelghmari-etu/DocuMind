package org.example.documind.service.impl;

import lombok.AllArgsConstructor;
import org.example.documind.dao.DocumentChunkRepository;
import org.example.documind.dto.search.SearchResultDTO;
import org.example.documind.service.interfaces.EmbeddingService;
import org.example.documind.service.interfaces.SearchService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.StringJoiner;

@Service
@AllArgsConstructor
public class SearchServiceImpl implements SearchService {
    private final DocumentChunkRepository documentChunkRepository;
    private final EmbeddingService embeddingService;

    @Override
    @Transactional(readOnly = true)
    public List<SearchResultDTO> search(String query, Long ownerId, Long collectionId, int limit) {
        float[] queryVector = embeddingService.embed(query);

        return documentChunkRepository.findNearest(toVectorLiteral(queryVector), ownerId, collectionId, limit).stream().map(row -> new SearchResultDTO(
                row.getChunkId(),
                row.getDocumentId(),
                row.getDocumentTitle(),
                row.getChunkIndex(),
                row.getContent(),
                row.getScore())).toList();
    }

    private static String toVectorLiteral(float[] vector) {
        StringJoiner joiner = new StringJoiner(",", "[", "]");
        for (float value : vector) {
            joiner.add(Float.toString(value));
        }
        return joiner.toString();
    }
}
