package org.example.documind.service.interfaces;

import org.example.documind.dto.search.SearchResultDTO;

import java.util.List;

public interface SearchService {
    default List<SearchResultDTO> search(String query, Long ownerId, int limit) {
        return search(query, ownerId, null, limit);
    }
    List<SearchResultDTO> search(String query, Long ownerId, Long collectionId, int limit);
}
