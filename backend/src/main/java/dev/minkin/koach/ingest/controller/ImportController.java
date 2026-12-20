package dev.minkin.koach.ingest.controller;

import dev.minkin.koach.ingest.fileImport.ImportFile;
import dev.minkin.koach.ingest.fileImport.ImportInProgressException;
import dev.minkin.koach.ingest.fileImport.ImportListing;
import dev.minkin.koach.ingest.fileImport.ImportService;
import dev.minkin.koach.ingest.fileImport.UnsupportedImportException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.List;

/**
 * Folder imports. Under /api/v1/ingest so the ingest token works with curl until the app has a login:
 *
 * <pre>
 * curl -H "Authorization: Bearer $TOKEN" https://koach.minkinlab.dev/api/v1/ingest/imports
 * curl -X POST -H "Authorization: Bearer $TOKEN" https://koach.minkinlab.dev/api/v1/ingest/imports/export.zip
 * curl -H "Authorization: Bearer $TOKEN" https://koach.minkinlab.dev/api/v1/ingest/imports/1
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/ingest/imports")
class ImportController {

    private final ImportService imports;

    ImportController(ImportService imports) {
        this.imports = imports;
    }

    @GetMapping
    List<ImportListing> list() throws IOException {
        return imports.list();
    }

    /** {@code .+} keeps the extension: without it "export.zip" can arrive as "export". */
    @PostMapping("/{filename:.+}")
    ResponseEntity<ImportFile> start(@PathVariable String filename) throws IOException {
        return ResponseEntity.accepted().body(imports.start(filename));
    }

    @GetMapping("/{id:\\d+}")
    ResponseEntity<ImportFile> get(@PathVariable long id) {
        return ResponseEntity.of(imports.get(id));
    }

    // ---------- errors ----------

    @ExceptionHandler(NoSuchFileException.class)
    ProblemDetail notFound(NoSuchFileException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No such file in imports: " + e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badName(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(UnsupportedImportException.class)
    ProblemDetail unsupported(UnsupportedImportException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(422), e.getMessage());
    }

    @ExceptionHandler(ImportInProgressException.class)
    ProblemDetail busy(ImportInProgressException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }
}
