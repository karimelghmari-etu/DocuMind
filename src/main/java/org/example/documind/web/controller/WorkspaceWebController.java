package org.example.documind.web.controller;

import lombok.RequiredArgsConstructor;
import org.example.documind.dto.chat.ConversationDTO;
import org.example.documind.dto.search.SearchResultDTO;
import org.example.documind.security.CustomUserDetails;
import org.example.documind.service.interfaces.ConversationService;
import org.example.documind.service.interfaces.SearchService;
import org.example.documind.web.exception.ConversationNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/** The History page (all conversations) and the Search page (semantic search from the navbar). */
@Controller
@RequiredArgsConstructor
public class WorkspaceWebController {

    static final int SEARCH_LIMIT = 10;
    static final int MAX_QUERY = 500;
    private static final int CONVERSATIONS_PER_PAGE = 20;

    private final ConversationService conversationService;
    private final SearchService searchService;

    /** Same threshold as the chat: below it, a passage is not shown as a match. */
    @Value("${app.rag.min-score}")
    private double minScore;

    private static void addUser(Model model, CustomUserDetails userDetails, String activePage, String currentPage) {
        String username = userDetails.getUsername();
        model.addAttribute("username", username);
        model.addAttribute("avatarInitial", username.substring(0, 1).toUpperCase());
        model.addAttribute("activePage", activePage);
        model.addAttribute("currentPage", currentPage);
    }

    // ---------------------------------------------------------------- history

    @GetMapping("/history")
    public String historyPage(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes) {

        String q = query == null ? "" : query.trim();

        PageRequest pageRequest = PageRequest.of(
                Math.max(page, 0),
                CONVERSATIONS_PER_PAGE,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));

        Page<ConversationDTO> conversationsPage =
                conversationService.searchConversations(userDetails.getId(), q, pageRequest);

        if (conversationsPage.getTotalPages() > 0 && page >= conversationsPage.getTotalPages()) {
            if (!q.isEmpty()) {
                redirectAttributes.addAttribute("q", q);   // keep the search; Spring encodes "é", "&", spaces...
            }
            redirectAttributes.addAttribute("page", conversationsPage.getTotalPages() - 1);
            return "redirect:/history";
        }

        addUser(model, userDetails, "history", "History");
        model.addAttribute("conversations", conversationsPage.getContent());
        model.addAttribute("conversationsPage", conversationsPage);
        model.addAttribute("q", q);
        return "history";
    }

    @PostMapping("/history/{conversationId}/delete")
    public String deleteConversation(
            @PathVariable Long conversationId,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        try {
            conversationService.deleteConversation(conversationId, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "Conversation deleted.");
        } catch (ConversationNotFoundException e) {
            redirectAttributes.addFlashAttribute("errorMessage", "This conversation no longer exists.");
        }
        return "redirect:/history";
    }

    // ---------------------------------------------------------------- search

    @GetMapping("/search")
    public String searchPage(
            @RequestParam(name = "q", required = false) String query,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model) {

        addUser(model, userDetails, "search", "Search");

        String q = query == null ? "" : query.strip();
        model.addAttribute("query", q);

        if (q.isEmpty()) {
            return "search";
        }
        if (q.length() > MAX_QUERY) {
            model.addAttribute("errorMessage", "Your search must be at most " + MAX_QUERY + " characters.");
            return "search";
        }

        List<SearchResultDTO> results = searchService.search(q, userDetails.getId(), SEARCH_LIMIT).stream()
                .filter(r -> r.score() >= minScore)
                .toList();
        model.addAttribute("results", results);
        return "search";
    }
}
