package org.example.documind.web;

import org.example.documind.domain.entity.Collection;
import org.example.documind.domain.entity.Conversation;
import org.example.documind.domain.entity.Document;
import org.example.documind.domain.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Asking questions inside one collection, from the browser pages. */
class CollectionChatWebTest extends WebTestSupport {

    private User alice;
    private User bob;
    private Document handbook;

    @BeforeEach
    void setUp() {
        alice = createUser("alice");
        bob = createUser("bob");
        handbook = createDocument(alice, "Handbook");
    }

    private Collection collection(User owner, String name, Document... documents) {
        Collection collection = Collection.builder().name(name).owner(owner).build();
        collection.getDocuments().addAll(List.of(documents));
        return collectionRepository.save(collection);
    }

    // ---------------------------------------------------------------- assistant page

    @Test
    void assistantOffersMyCollectionsOnly() throws Exception {
        Collection mine = collection(alice, "Machine learning", handbook);
        collection(bob, "Bob private", createDocument(bob, "Bob doc"));

        mvc.perform(get("/assistant").with(as(alice)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"scopeSelect\"")))
                .andExpect(content().string(containsString("All my documents")))
                .andExpect(content().string(containsString("value=\"" + mine.getId() + "\"")))
                .andExpect(content().string(containsString("Machine learning (1)")))
                .andExpect(content().string(not(containsString("Bob private"))));
    }

    @Test
    void withoutCollectionsTheAssistantSuggestsCreatingOne() throws Exception {
        mvc.perform(get("/assistant").with(as(bob)))
                .andExpect(content().string(containsString("Create a collection")));
    }

    // ---------------------------------------------------------------- creating a conversation from the page

    @Test
    void conversationCreatedFromThePageKeepsItsCollection() throws Exception {
        Collection hr = collection(alice, "HR", handbook);

        mvc.perform(post("/assistant/conversations").with(as(alice)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"collectionId\": " + hr.getId() + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.collectionId").value(hr.getId()))
                .andExpect(jsonPath("$.collectionName").value("HR"));

        mvc.perform(get("/assistant/conversations").with(as(alice)))
                .andExpect(jsonPath("$[0].collectionName").value("HR"));
    }

    @Test
    void conversationWithoutCollectionSearchesEverything() throws Exception {
        mvc.perform(post("/assistant/conversations").with(as(alice)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"collectionId\": null}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.collectionId").value(nullValue()));
    }

    @Test
    void someoneElsesCollectionIsRefused() throws Exception {
        Collection alicesHr = collection(alice, "HR", handbook);

        mvc.perform(post("/assistant/conversations").with(as(bob)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"collectionId\": " + alicesHr.getId() + "}"))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- collection pages

    @Test
    void collectionPageHasAnAskButtonWhenItHasDocuments() throws Exception {
        Collection hr = collection(alice, "HR", handbook);

        mvc.perform(get("/collections/{id}", hr.getId()).with(as(alice)))
                .andExpect(content().string(containsString("href=\"/assistant?collection=" + hr.getId() + "\"")))
                .andExpect(content().string(containsString("Ask this collection")));
    }

    @Test
    void emptyCollectionExplainsWhyThereIsNoAskButton() throws Exception {
        Collection empty = collection(alice, "Empty");

        mvc.perform(get("/collections/{id}", empty.getId()).with(as(alice)))
                .andExpect(content().string(not(containsString("Ask this collection"))))
                .andExpect(content().string(containsString("Add a document below to ask questions")));
    }

    @Test
    void collectionCardsLinkToAskOnlyWhenNotEmpty() throws Exception {
        Collection hr = collection(alice, "HR", handbook);
        Collection empty = collection(alice, "Empty");

        mvc.perform(get("/collections").with(as(alice)))
                .andExpect(content().string(containsString("href=\"/assistant?collection=" + hr.getId() + "\"")))
                .andExpect(content().string(not(containsString("href=\"/assistant?collection=" + empty.getId() + "\""))));
    }

    // ---------------------------------------------------------------- history

    @Test
    void historyShowsWhichCollectionAConversationSearched() throws Exception {
        Collection hr = collection(alice, "HR policies", handbook);
        conversationRepository.save(Conversation.builder().title("Vacation days").user(alice).collection(hr).build());
        conversationRepository.save(Conversation.builder().title("General question").user(alice).build());

        mvc.perform(get("/history").with(as(alice)))
                .andExpect(content().string(containsString("HR policies")))
                .andExpect(content().string(containsString("href=\"/collections/" + hr.getId() + "\"")));
    }
}
