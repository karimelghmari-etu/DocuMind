package org.example.documind.service.impl;

import lombok.AllArgsConstructor;
import org.example.documind.dao.*;
import org.example.documind.domain.entity.Collection;
import org.example.documind.domain.entity.Document;
import org.example.documind.domain.entity.ProcessingJob;
import org.example.documind.domain.entity.User;
import org.example.documind.domain.enums.DocumentStatus;
import org.example.documind.domain.enums.ProcessingStatus;
import org.example.documind.dto.document.DocumentDTO;
import org.example.documind.dto.document.DocumentDetailDTO;
import org.example.documind.dto.document.StoredFile;
import org.example.documind.domain.entity.DocumentChunk;
import java.util.Comparator;
import org.example.documind.dto.document.DocumentStatusDTO;
import org.example.documind.dto.document.DocumentUpdateDTO;
import org.example.documind.dto.document.DocumentUploadDTO;
import org.example.documind.service.interfaces.DocumentService;
import org.example.documind.service.interfaces.FileStorageService;
import org.example.documind.web.exception.DocumentNotFoundException;
import org.example.documind.web.exception.FileStorageException;
import org.example.documind.web.exception.InvalidDocumentStateException;
import org.example.documind.web.exception.InvalidFileException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set;

@Service
@AllArgsConstructor
public class DocumentServiceImpl implements DocumentService {
    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final UserRepository userRepository;
    private final ProcessingJobRepository processingJobRepository;
    private final CollectionRepository collectionRepository;
    private final FileStorageService fileStorageService;

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "application/pdf",
            "text/plain",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    );

    private DocumentDTO mapToDTO(Document document){
        return new DocumentDTO(
                document.getId(),
                document.getTitle(),
                document.getStatus(),
                document.getUploadedAt(),
                document.getContentType(),
                document.getFileSize()
        );
    }

    @Override
    public List<DocumentDTO> getDocumentsByOwnerId(Long ownerId) {
        return documentRepository.findByOwnerId(ownerId).stream().map(this::mapToDTO).toList();
    }

    @Override
    public DocumentDTO getDocumentById(Long documentId, Long ownerId) {
        return documentRepository.findByIdAndOwnerId(documentId, ownerId)
                .map(this::mapToDTO).orElseThrow(() -> new DocumentNotFoundException("Document not found"));
    }

    @Override
    public List<DocumentDTO> getDocumentByOwnerIdAndStatus(Long ownerId, DocumentStatus status) {
        return documentRepository.findByOwnerIdAndStatus(ownerId, status).stream().map(this::mapToDTO).toList();
    }

    @Override
    @Transactional
    public DocumentDTO uploadDocument(DocumentUploadDTO documentUploadDTO, Long ownerId) {
        String title;
        String storedPath;

        MultipartFile file = documentUploadDTO.getFile();
        if (file == null || file.isEmpty()){
            throw new InvalidFileException("File is required");
        }

        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_TYPES.contains(contentType)){
            throw new InvalidFileException("Unsupported file type");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new InvalidFileException("File name is required");
        }

        User user = userRepository.findById(ownerId).orElseThrow(() -> new IllegalStateException("User not found"));

        if (documentUploadDTO.getTitle() == null || documentUploadDTO.getTitle().isBlank()){
            title = originalFilename;
        } else {
            title = documentUploadDTO.getTitle();
        }

        storedPath = fileStorageService.store(file, ownerId);
        try {
            Document document = Document.builder()
                    .title(title)
                    .filename(originalFilename)
                    .filePath(storedPath)
                    .contentType(contentType)
                    .fileSize(file.getSize())
                    .owner(user)
                    .build();
            Document saved = documentRepository.save(document);

            ProcessingJob processingJob = ProcessingJob.builder()
                    .document(saved)
                    .build();
            processingJobRepository.save(processingJob);

            return mapToDTO(saved);
        } catch (RuntimeException e) {
            fileStorageService.delete(storedPath);
            throw e;
        }
    }

    @Override
    @Transactional
    public DocumentDTO updateDocument(Long documentId, DocumentUpdateDTO documentUpdateDTO, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));
        document.setTitle(documentUpdateDTO.getTitle().trim());
        return mapToDTO(document);
    }

    @Override
    @Transactional
    public void deleteDocument(Long documentId, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));
        for (Collection collection : collectionRepository.findByDocumentsId(documentId)){
            collection.getDocuments().remove(document);
        }
        documentRepository.delete(document);
        documentRepository.flush();
        try {
            fileStorageService.delete(document.getFilePath());
        } catch (FileStorageException e){
            // the file couldnt be deleted; the database delete still goes ahead
        }
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentStatusDTO getDocumentStatus(Long documentId, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));

        ProcessingJob job = processingJobRepository.findByDocumentId(documentId).orElse(null);
        long chunkCount = documentChunkRepository.countByDocumentId(documentId);

        if (job == null){
            return new DocumentStatusDTO(documentId, document.getStatus(), null, null, chunkCount, document.getUploadedAt());
        }
        return new DocumentStatusDTO(documentId, document.getStatus(), job.getStatus(), job.getErrorMessage(), chunkCount, job.getUpdatedAt());
    }

    @Override
    @Transactional
    public void reprocessDocument(Long documentId, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));
        ProcessingJob job = processingJobRepository.findByDocumentId(documentId).orElseThrow(() -> new IllegalStateException("Processing job missing"));

        if (job.getStatus() != ProcessingStatus.FAILED){
            throw new InvalidDocumentStateException("Only failed documents can be reprocessed");
        }

        job.setStatus(ProcessingStatus.QUEUED);
        job.setErrorMessage(null);
        document.setStatus(DocumentStatus.PENDING);
    }
    @Override
    @Transactional(readOnly = true)
    public DocumentDetailDTO getDocumentDetail(Long documentId, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));

        List<DocumentDetailDTO.CollectionRef> collections = collectionRepository.findByDocumentsId(documentId).stream()
                .filter(c -> c.getOwner().getId().equals(ownerId))
                .map(c -> new DocumentDetailDTO.CollectionRef(c.getId(), c.getName()))
                .toList();

        List<DocumentDetailDTO.Passage> passages = documentChunkRepository.findByDocumentId(documentId).stream()
                .sorted(Comparator.comparingInt(DocumentChunk::getChunkIndex))
                .map(c -> new DocumentDetailDTO.Passage(c.getChunkIndex(), c.getContent()))
                .toList();

        return new DocumentDetailDTO(
                document.getId(),
                document.getTitle(),
                document.getFilename(),
                document.getContentType(),
                document.getFileSize() == null ? 0 : document.getFileSize(),
                document.getStatus(),
                document.getUploadedAt(),
                collections,
                passages);
    }

    @Override
    @Transactional(readOnly = true)
    public StoredFile getDocumentFile(Long documentId, Long ownerId) {
        Document document = documentRepository.findByIdAndOwnerId(documentId, ownerId).orElseThrow(() -> new DocumentNotFoundException("Document not found"));
        return new StoredFile(
                fileStorageService.load(document.getFilePath()),
                document.getFilename(),
                document.getContentType(),
                document.getFileSize() == null ? 0 : document.getFileSize());
    }

    @Override
    @Transactional(readOnly = true)
    public List<DocumentDTO> getRecentDocuments(Long ownerId) {

        return documentRepository
                .findTop5ByOwnerIdOrderByUploadedAtDesc(ownerId)
                .stream()
                .map(this::mapToDTO)
                .toList();
    }

    @Override
    public Page<DocumentDTO> getDocumentsPage(Long ownerId, Pageable pageable) {
        return documentRepository.findByOwnerId(ownerId, pageable).map(this::mapToDTO);
    }

    @Override
    public long countDocumentsByStatus(Long ownerId, DocumentStatus status) {
        return documentRepository.countByOwnerIdAndStatus(ownerId, status);
    }
}

