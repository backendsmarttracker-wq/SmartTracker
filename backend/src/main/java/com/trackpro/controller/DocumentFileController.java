package com.trackpro.controller;

import com.trackpro.exception.BadRequestException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/document-files")
public class DocumentFileController {
    private static final long MAX_BYTES = 15L * 1024 * 1024;
    private static final Set<String> EXTENSIONS = Set.of("pdf", "doc", "docx", "xls", "xlsx", "csv", "txt", "png", "jpg", "jpeg");
    private final Path root;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.repository.DocumentRepository documents;
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.repository.UserRepository users;

    public DocumentFileController(@Value("${trackpro.uploads.path:/app/uploads}") String path) throws IOException {
        root = Path.of(path).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, String> upload(@RequestPart("file") MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > MAX_BYTES) throw new BadRequestException("File must be between 1 byte and 15 MB");
        String original = file.getOriginalFilename() == null ? "document" : file.getOriginalFilename();
        String extension = original.contains(".") ? original.substring(original.lastIndexOf('.') + 1).toLowerCase() : "";
        if (!EXTENSIONS.contains(extension)) throw new BadRequestException("Unsupported document type");
        String stored = UUID.randomUUID() + "." + extension;
        Files.copy(file.getInputStream(), root.resolve(stored), StandardCopyOption.REPLACE_EXISTING);
        return Map.of("fileUrl", "/api/documents/files/" + stored, "fileName", original);
    }

    @GetMapping("/{fileName:.+}")
    public ResponseEntity<Resource> download(@PathVariable String fileName) throws IOException {
        if(!com.trackpro.security.CurrentUser.isRoot()){
            var user=users.findById(com.trackpro.security.CurrentUser.userId()).orElseThrow(()->new com.trackpro.exception.NotFoundException("User not found"));
            boolean allowed=documents.findByFileUrl("/api/documents/files/"+fileName).stream().anyMatch(document->document.getOrganisation()!=null&&user.getOrganisation()!=null&&document.getOrganisation().getId().equals(user.getOrganisation().getId())||document.getOrganisation()==null&&document.getCreatedBy()!=null&&document.getCreatedBy().getId().equals(user.getId()));
            if(!allowed)return ResponseEntity.notFound().build();
        }
        Path file = root.resolve(fileName).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) return ResponseEntity.notFound().build();
        Resource resource = new UrlResource(file.toUri());
        String contentType = Files.probeContentType(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + file.getFileName() + "\"")
                .body(resource);
    }
}
