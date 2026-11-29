package org.example.documind.web;

import org.example.documind.domain.entity.Document;
import org.example.documind.domain.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Renaming a document from its page, and the 404 for a file that is not yours. */
class DocumentRenameWebTest extends WebTestSupport {

    private User alice;
    private User bob;
    private Document notes;

    @BeforeEach
    void setUp() {
        alice = createUser("alice");
        bob = createUser("bob");
        notes = createDocument(alice, "Old title");
    }

    private String titleInDatabase() {
        return documentRepository.findById(notes.getId()).orElseThrow().getTitle();
    }

    @Test
    void documentPageHasTheRenameForm() throws Exception {
        mvc.perform(get("/documents/{id}", notes.getId()).with(as(alice)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("action=\"/documents/" + notes.getId() + "/rename\"")))
                .andExpect(content().string(containsString("name=\"title\"")));
    }

    @Test
    void renameSavesTheTrimmedTitle() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice)).with(csrf())
                        .param("title", "   Cours de réseaux   "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/documents/" + notes.getId()))
                .andExpect(flash().attribute("successMessage", "Document renamed."));

        assertEquals("Cours de réseaux", titleInDatabase());
    }

    @Test
    void blankTitleIsRefused() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice)).with(csrf())
                        .param("title", "    "))
                .andExpect(redirectedUrl("/documents/" + notes.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertEquals("Old title", titleInDatabase());
    }

    @Test
    void missingTitleIsRefused() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice)).with(csrf()))
                .andExpect(redirectedUrl("/documents/" + notes.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertEquals("Old title", titleInDatabase());
    }

    @Test
    void titleLongerThanTheColumnIsRefused() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice)).with(csrf())
                        .param("title", "x".repeat(256)))
                .andExpect(redirectedUrl("/documents/" + notes.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertEquals("Old title", titleInDatabase());
    }

    @Test
    void titleOfExactly255CharactersIsAccepted() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice)).with(csrf())
                        .param("title", "x".repeat(255)))
                .andExpect(flash().attributeExists("successMessage"));

        assertEquals(255, titleInDatabase().length());
    }

    @Test
    void someoneElsesDocumentCannotBeRenamed() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(bob)).with(csrf())
                        .param("title", "Hacked"))
                .andExpect(redirectedUrl("/documents"))
                .andExpect(flash().attribute("errorMessage", "This document no longer exists."));

        assertEquals("Old title", titleInDatabase());
    }

    @Test
    void renameWithoutCsrfTokenIsForbidden() throws Exception {
        mvc.perform(post("/documents/{id}/rename", notes.getId()).with(as(alice))
                        .param("title", "New"))
                .andExpect(status().isForbidden());

        assertEquals("Old title", titleInDatabase());
    }

    // ---------------------------------------------------------------- the file of a document that is not yours

    @Test
    void fileOfSomeoneElsesDocumentIs404() throws Exception {
        // A real 404 status (rendered as error/404.html in the browser), not a 200 with plain text.
        mvc.perform(get("/documents/{id}/file", notes.getId()).with(as(bob)))
                .andExpect(status().isNotFound());
    }

    @Test
    void fileOfUnknownDocumentIs404() throws Exception {
        mvc.perform(get("/documents/{id}/file", 999_999_999L).with(as(alice)))
                .andExpect(status().isNotFound());
    }
}
