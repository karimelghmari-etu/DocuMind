package org.example.documind.web.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.documind.domain.enums.DocumentStatus;
import org.example.documind.dto.document.*;
import org.example.documind.security.CustomUserDetails;
import org.example.documind.service.interfaces.DocumentService;
import org.example.documind.web.exception.DocumentNotFoundException;
import org.example.documind.web.exception.FileStorageException;
import org.example.documind.web.exception.InvalidDocumentStateException;
import org.example.documind.web.exception.InvalidFileException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Browser pages for documents. Errors never leave this page as raw JSON:
 * they are caught here and shown as a red flash message on /documents.
 */
@Controller
@RequiredArgsConstructor
@Slf4j
public class DocumentsWebController {

    private final DocumentService documentService;

    /** Shown to the browser so documents.js can reject big files before uploading them. */
    @Value("${spring.servlet.multipart.max-file-size:1MB}")
    private String maxFileSize;
    private static final int DOCUMENTS_PER_PAGE = 12;
    @GetMapping("/documents")
    public String documentsPage(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes) {

        Long userId = userDetails.getId();

        // Newest first; id breaks ties so two documents uploaded in the same instant
        // always come in the same order and never jump between pages.
        PageRequest pageRequest = PageRequest.of(
                Math.max(page, 0),
                DOCUMENTS_PER_PAGE,
                Sort.by(Sort.Direction.DESC, "uploadedAt").and(Sort.by(Sort.Direction.DESC, "id")));

        Page<DocumentDTO> documentsPage = documentService.getDocumentsPage(userId, pageRequest);

        // ?page=99, or the last page became empty after a delete: go to the real last page.
        if (documentsPage.getTotalPages() > 0 && page >= documentsPage.getTotalPages()) {
            redirectAttributes.addAttribute("page", documentsPage.getTotalPages() - 1);
            return "redirect:/documents";
        }

        String username = userDetails.getUsername();
        model.addAttribute("username", username);
        model.addAttribute("avatarInitial", username.substring(0, 1).toUpperCase());
        model.addAttribute("activePage", "documents");
        model.addAttribute("currentPage", "Documents");
        model.addAttribute("maxFileSize", maxFileSize);

        model.addAttribute("documents", documentsPage.getContent());   // the existing card loop keeps working
        model.addAttribute("documentsPage", documentsPage);            // for the page links and the total count
        model.addAttribute("indexedCount", documentService.countDocumentsByStatus(userId, DocumentStatus.INDEXED));
        model.addAttribute("waitingCount",
                documentService.countDocumentsByStatus(userId, DocumentStatus.PENDING)
                        + documentService.countDocumentsByStatus(userId, DocumentStatus.PROCESSING));
        model.addAttribute("failedCount", documentService.countDocumentsByStatus(userId, DocumentStatus.FAILED));

        return "documents";
    }

    @PostMapping(
            value = "/documents/upload",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public String uploadDocument(
            @Valid @ModelAttribute DocumentUploadDTO documentUploadDTO,
            BindingResult bindingResult,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "The title must be at most 255 characters."
            );
            return "redirect:/documents";
        }

        try {
            documentService.uploadDocument(
                    documentUploadDTO,
                    userDetails.getId()
            );
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Document uploaded successfully!"
            );
        } catch (InvalidFileException e) {
            // "File is required", "Unsupported file type", ... : safe to show.
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        } catch (FileStorageException e) {
            log.error("Could not store uploaded file", e);
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Could not save the file. Please try again."
            );
        }

        return "redirect:/documents";
    }

    @PostMapping("/documents/{documentId}/delete")
    public String deleteDocument(
            @PathVariable Long documentId,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        try {
            documentService.deleteDocument(
                    documentId,
                    userDetails.getId()
            );
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Document deleted successfully!"
            );
        } catch (DocumentNotFoundException e) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "This document no longer exists."
            );
        }

        return "redirect:/documents";
    }

    @PostMapping("/documents/{documentId}/reprocess")
    public String reprocessDocument(
            @PathVariable Long documentId,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        try {
            documentService.reprocessDocument(
                    documentId,
                    userDetails.getId()
            );
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Document reprocessing requested!"
            );
        } catch (DocumentNotFoundException e) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "This document no longer exists."
            );
        } catch (InvalidDocumentStateException e) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Only failed documents can be reprocessed."
            );
        }

        return "redirect:/documents";
    }

    // ---------------------------------------------------------------- open, read, print, download

    /** Types the browser may show inline. Anything else is always downloaded. */
    private static final java.util.Set<String> INLINE_TYPES = java.util.Set.of("application/pdf", "text/plain");

    @GetMapping("/documents/{documentId}")
    public String documentPage(
            @PathVariable Long documentId,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model,
            RedirectAttributes redirectAttributes) {

        DocumentDetailDTO document;
        try {
            document = documentService.getDocumentDetail(documentId, userDetails.getId());
        } catch (DocumentNotFoundException e) {
            redirectAttributes.addFlashAttribute("errorMessage", "This document no longer exists.");
            return "redirect:/documents";
        }

        String username = userDetails.getUsername();
        model.addAttribute("username", username);
        model.addAttribute("avatarInitial", username.substring(0, 1).toUpperCase());
        model.addAttribute("activePage", "documents");
        model.addAttribute("currentPage", document.title());
        model.addAttribute("document", document);
        return "document";
    }

    /**
     * The uploaded file. Shown in the browser (PDF, text) so it can be read and printed,
     * or downloaded with ?download=true. Only the owner can get it: anyone else gets 404.
     */
    @GetMapping("/documents/{documentId}/file")
    public ResponseEntity<Resource> documentFile(
            @PathVariable Long documentId,
            @RequestParam(defaultValue = "false") boolean download,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        StoredFile file;

        try {
            file = documentService.getDocumentFile(documentId, userDetails.getId());
        } catch (DocumentNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        boolean inline = !download && file.contentType() != null && INLINE_TYPES.contains(file.contentType());
        MediaType type = mediaTypeOrBinary(file.contentType());
        if ("text/plain".equals(file.contentType())) {
            type = new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8);
        }

        ContentDisposition disposition = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(file.filename() == null ? "document" : file.filename(), java.nio.charset.StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(file.resource());
    }

    private static MediaType mediaTypeOrBinary(String contentType) {
        try {
            return contentType == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(contentType);
        } catch (org.springframework.util.InvalidMimeTypeException e) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    /**
     * Polled by documents.js while a document is PENDING or PROCESSING,
     * so its badge updates without reloading the page.
     * Another user's document gives 404 (DocumentNotFoundException → GlobalExceptionHandler).
     */
    @GetMapping("/documents/{documentId}/status")
    @ResponseBody
    public DocumentStatusDTO documentStatus(
            @PathVariable Long documentId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {

        return documentService.getDocumentStatus(
                documentId,
                userDetails.getId()
        );
    }

    @PostMapping("/documents/{documentId}/rename")
    public String renameDocument(
            @PathVariable Long documentId,
            @Valid @ModelAttribute DocumentUpdateDTO documentUpdateDTO,
            BindingResult bindingResult,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            RedirectAttributes redirectAttributes){
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "The title must be between 1 and 255 characters."
            );
            return "redirect:/documents/" + documentId;
        }
        try {
            documentService.updateDocument(documentId, documentUpdateDTO, userDetails.getId());
        } catch (DocumentNotFoundException e){
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "This document no longer exists."
            );
            return "redirect:/documents";
        }

        redirectAttributes.addFlashAttribute(
                "successMessage",
                "Document renamed."
        );
        return "redirect:/documents/" + documentId;
    }
}
