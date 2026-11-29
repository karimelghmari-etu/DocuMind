package org.example.documind.web;

import org.example.documind.domain.entity.Conversation;
import org.example.documind.domain.entity.Document;
import org.example.documind.domain.entity.User;
import org.example.documind.domain.enums.DocumentStatus;
import org.example.documind.dto.chat.ConversationDTO;
import org.example.documind.dto.document.DocumentDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Documents (12 per page) and History (20 per page, searched by title on the server). */
class PaginationWebTest extends WebTestSupport {

    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        alice = createUser("alice");
        bob = createUser("bob");
    }

    /** "Doc 01" ... "Doc n", saved in that order, so "Doc n" is the newest. */
    private void createDocuments(User owner, int n) {
        for (int i = 1; i <= n; i++) {
            createDocument(owner, String.format("Doc %02d", i));
        }
    }

    private void createConversations(User owner, String prefix, int n) {
        for (int i = 1; i <= n; i++) {
            conversationRepository.save(Conversation.builder()
                    .title(String.format("%s %02d", prefix, i)).user(owner).build());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> listInModel(MvcResult result, String name) {
        return (List<T>) result.getModelAndView().getModel().get(name);
    }

    // ---------------------------------------------------------------- documents

    @Test
    void firstPageShowsTheTwelveNewestDocuments() throws Exception {
        createDocuments(alice, 14);

        MvcResult result = mvc.perform(get("/documents").with(as(alice)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("documents", hasSize(12)))
                .andExpect(content().string(containsString("1–12")))
                .andExpect(content().string(containsString("14 documents")))
                .andReturn();

        List<DocumentDTO> documents = listInModel(result, "documents");
        assertEquals("Doc 14", documents.get(0).getTitle());
        assertEquals("Doc 03", documents.get(11).getTitle());
    }

    @Test
    void secondPageShowsTheRest() throws Exception {
        createDocuments(alice, 14);

        MvcResult result = mvc.perform(get("/documents").param("page", "1").with(as(alice)))
                .andExpect(model().attribute("documents", hasSize(2)))
                .andExpect(content().string(containsString("13–14")))
                .andReturn();

        List<DocumentDTO> documents = listInModel(result, "documents");
        assertEquals(List.of("Doc 02", "Doc 01"), documents.stream().map(DocumentDTO::getTitle).toList());
    }

    @Test
    void pagePastTheEndRedirectsToTheLastPage() throws Exception {
        createDocuments(alice, 14);

        mvc.perform(get("/documents").param("page", "9").with(as(alice)))
                .andExpect(redirectedUrl("/documents?page=1"));
    }

    @Test
    void negativePageShowsTheFirstPage() throws Exception {
        createDocuments(alice, 14);

        mvc.perform(get("/documents").param("page", "-4").with(as(alice)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("documents", hasSize(12)));
    }

    @Test
    void pageThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(get("/documents").param("page", "abc").with(as(alice)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anyPageOfAnEmptyLibraryShowsTheEmptyState() throws Exception {
        mvc.perform(get("/documents").param("page", "3").with(as(alice)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No documents yet")));
    }

    @Test
    void fewDocumentsMeanNoPageLinks() throws Exception {
        createDocuments(alice, 3);

        mvc.perform(get("/documents").with(as(alice)))
                .andExpect(content().string(not(containsString("class=\"pager\""))));
    }

    @Test
    void statusCountsCoverAllDocumentsNotOnlyThisPage() throws Exception {
        createDocuments(alice, 13);
        Document broken = createDocument(alice, "Broken");
        broken.setStatus(DocumentStatus.FAILED);
        documentRepository.save(broken);
        createDocuments(bob, 5);   // never counted for alice

        mvc.perform(get("/documents").with(as(alice)))
                .andExpect(model().attribute("indexedCount", 13L))
                .andExpect(model().attribute("failedCount", 1L))
                .andExpect(model().attribute("waitingCount", 0L));
    }

    @Test
    void pagesOnlyContainMyDocuments() throws Exception {
        createDocuments(alice, 2);
        createDocument(bob, "Bob private");

        mvc.perform(get("/documents").with(as(alice)))
                .andExpect(model().attribute("documents", hasSize(2)))
                .andExpect(content().string(not(containsString("Bob private"))));
    }

    // ---------------------------------------------------------------- history

    @Test
    void historyShowsTwentyPerPageNewestFirst() throws Exception {
        createConversations(alice, "Question", 25);

        MvcResult result = mvc.perform(get("/history").with(as(alice)))
                .andExpect(model().attribute("conversations", hasSize(20)))
                .andExpect(content().string(containsString("25 conversations")))
                .andReturn();

        List<ConversationDTO> conversations = listInModel(result, "conversations");
        assertEquals("Question 25", conversations.get(0).title());
    }

    @Test
    void searchMatchesPartOfTheTitleIgnoringCase() throws Exception {
        conversationRepository.save(Conversation.builder().title("Vacation days").user(alice).build());
        conversationRepository.save(Conversation.builder().title("Sick leave").user(alice).build());
        conversationRepository.save(Conversation.builder().title("Paid VACATION rules").user(alice).build());

        mvc.perform(get("/history").param("q", "  vacation ").with(as(alice)))
                .andExpect(model().attribute("conversations", hasSize(2)))
                .andExpect(model().attribute("q", "vacation"))
                .andExpect(content().string(containsString("2 conversations found")))
                .andExpect(content().string(not(containsString("Sick leave"))));
    }

    @Test
    void searchNeverShowsSomeoneElsesConversations() throws Exception {
        conversationRepository.save(Conversation.builder().title("Bob vacation").user(bob).build());

        mvc.perform(get("/history").param("q", "vacation").with(as(alice)))
                .andExpect(model().attribute("conversations", hasSize(0)))
                .andExpect(content().string(containsString("No conversation title contains")));
    }

    @Test
    void pageLinksKeepTheSearch() throws Exception {
        createConversations(alice, "Question", 25);

        // In HTML the & between the parameters is written &amp;
        mvc.perform(get("/history").param("q", "question").with(as(alice)))
                .andExpect(content().string(containsString("/history?page=1&amp;q=question")));
    }

    @Test
    void historyPagePastTheEndKeepsTheSearchAndEncodesIt() throws Exception {
        conversationRepository.save(Conversation.builder().title("C&C café").user(alice).build());

        mvc.perform(get("/history").param("q", "C&C café").param("page", "7").with(as(alice)))
                .andExpect(status().is3xxRedirection())
                // & must be %26, or "C" and "C café" would become two parameters; the space may be + in a query.
                .andExpect(redirectedUrl("/history?q=C%26C+caf%C3%A9&page=0"));
    }
}
