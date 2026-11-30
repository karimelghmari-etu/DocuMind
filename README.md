# DocuMind

DocuMind is a web application for asking questions about your own course documents.
You upload PDF, Word or text files; DocuMind reads them, splits them into passages and
indexes them. The AI assistant then answers questions **using only your documents**, and
every answer cites the passages it comes from, so you can open the document and check.

Projet de fin de module — Java Enterprise Edition (JEE), ENSAM Casablanca.

---

## Features

- **Accounts:** register and sign in (session for the web pages, JWT for the REST API), change password.
- **Documents (CRUD):** upload PDF / DOCX / TXT up to 50 MB, list with pagination, open in the browser,
  print, download, rename, delete, reprocess a failed document.
- **Background indexing:** each upload creates a processing job; a scheduler extracts the text,
  cuts it into overlapping chunks and computes an embedding (vector) for each chunk.
- **Collections (CRUD):** group documents (for example one collection per course); a document can be in several collections.
- **AI assistant (RAG):** ask a question about all your documents or about one collection.
  The most relevant passages are found with **pgvector** in PostgreSQL and sent to the language model,
  which answers with numbered citations `[1]`, `[2]` linked to the sources.
- **History:** every conversation is saved, searchable by title and paginated.
- **Semantic search:** find passages by meaning, not only by exact words.
- **Dashboard:** counts, recent documents, recent conversations and suggested questions.
- **Interface:** Thymeleaf pages, light and dark theme, responsive layout, custom error pages (404, 403, 413, 500).

## Screenshots

**Dashboard**: suggested questions, recent documents and activity.

![Dashboard](docs/screenshots/dashboard.png)

**Assistant**: the answer cites its sources with numbered references.

![Assistant](docs/screenshots/assistant.png)

**Document**: the PDF viewer, questions about this document, and its indexed passages.

![Document](docs/screenshots/document.png)

**Semantic search**: passages found by meaning, with a similarity score.

![Search](docs/screenshots/search.png)

| Sign in | Create an account |
|---|---|
| ![Sign in](docs/screenshots/login.png) | ![Register](docs/screenshots/register.png) |
| **Documents** | **Collections** |
| ![Documents](docs/screenshots/documents.png) | ![Collections](docs/screenshots/collections.png) |
| **One collection** | **History** |
| ![Collection](docs/screenshots/collection.png) | ![History](docs/screenshots/history.png) |
| **Settings** | **Error page (404)** |
| ![Settings](docs/screenshots/settings.png) | ![404](docs/screenshots/error-404.png) |
| **Dark theme** | |
| ![Dark theme](docs/screenshots/dashboard-dark.png) | |

## Technologies

| Layer | Technology |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 4.1, Spring MVC, Spring Data JPA (Hibernate 7), Spring Security 7 |
| Database | PostgreSQL 17 with the **pgvector** extension (Docker) |
| Schema | **Flyway** migrations (`src/main/resources/db/migration`), `ddl-auto=validate` |
| Views | Thymeleaf, HTML, CSS, JavaScript |
| Text extraction | Apache Tika (PDF, DOCX, TXT) |
| Embeddings | all-MiniLM-L6-v2 through LangChain4j, runs locally inside the app (384 dimensions) |
| Language model | Groq (default), Ollama (local) or Claude — chosen with one property |
| Tests | JUnit 5, MockMvc, **Testcontainers** (a real PostgreSQL + pgvector in Docker) |

## Architecture

The code follows a layered architecture, package `org.example.documind`:

```
domain/entity      JPA entities: User, Role, Document, DocumentChunk, Collection,
                   Conversation, Message, SourceReference, ProcessingJob
domain/enums       DocumentStatus, ProcessingStatus, MessageRole, RoleName
dao                Spring Data JPA repositories (one per entity)
dto                Data transfer objects, with Bean Validation annotations
service/interfaces Business interfaces
service/impl       Implementations: documents, collections, chunking, embeddings,
                   search, RAG, conversations, processing scheduler, ...
service/llm        Language model clients (Groq, Ollama, Claude)
security           Spring Security configuration, JWT filter, user details
web/controller     *WebController: Thymeleaf pages   ·   *Controller: REST API under /api
web/exception      Business exceptions and the global exception handler
```

How a question is answered:

1. The question is turned into a vector with the embedding model.
2. PostgreSQL returns the closest chunks of the user's indexed documents (`ORDER BY embedding <=> query LIMIT k`),
   only inside the chosen collection if there is one.
3. The passages, the question and the last messages of the conversation are sent to the language model.
4. The answer and its cited sources are saved in the conversation.

## Data model

Main relations (the full schema is in `V1__init_schema.sql`):

- `User` 1 — * `Document`, `Collection`, `Conversation`; `User` * — * `Role`
- `Document` 1 — * `DocumentChunk` (text + `vector(384)` embedding) and 1 — * `ProcessingJob`
- `Collection` * — * `Document` (table `collection_documents`)
- `Conversation` 1 — * `Message`; a conversation can be limited to one `Collection`
- `Message` 1 — * `SourceReference` → `DocumentChunk`

---

## How we used Spring

### Spring Data JPA — entities

The 9 entities are in `domain/entity`. They all follow the same pattern:

```java
@Entity
@Table(name = "documents")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder   // Lombok
public class Document {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)   // PostgreSQL identity column
    private Long id;

    @Column(nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)                          // stored as 'INDEXED', not as 0, 1, 2
    @Column(nullable = false)
    @Builder.Default
    private DocumentStatus status = DocumentStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)                    // the owner is loaded only when used
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, updatable = false)
    private LocalDateTime uploadedAt;

    @PrePersist                                           // set by JPA just before the INSERT
    protected void onCreate() { this.uploadedAt = LocalDateTime.now(); }
}
```

Our choices:

- **Associations.**
  - `@ManyToOne` on the owning side, always `FetchType.LAZY`, so loading a document does not also load its owner.
  - `@OneToMany(mappedBy = ..., cascade = CascadeType.ALL, orphanRemoval = true)` where the parent owns its
    children: a conversation owns its messages, and a message owns its sources. Deleting a conversation deletes them too.
  - `@ManyToMany` + `@JoinTable` for `Collection` ↔ `Document` (table `collection_documents`) and
    `User` ↔ `Role` (table `user_roles`, loaded `EAGER` because Spring Security needs the roles at every login).
- **Enums** (`DocumentStatus`, `ProcessingStatus`, `MessageRole`, `RoleName`) are stored with `EnumType.STRING`,
  so reordering an enum never changes the meaning of existing rows. The database also has `CHECK` constraints on these columns.
- **Dates** (`createdAt`, `uploadedAt`) are filled in `@PrePersist` methods, and are `updatable = false`.
- **Vectors.** `DocumentChunk.embedding` is a `float[]` mapped to the PostgreSQL `vector(384)` type
  with Hibernate's vector support:
  ```java
  @JdbcTypeCode(SqlTypes.VECTOR)
  @Array(length = 384)
  @Column(nullable = false)
  private float[] embedding;
  ```
- **The schema is not generated by Hibernate.**
  - Flyway creates it from the versioned SQL files, with named constraints
    (`pk_documents`, `fk_documents_owner`, `uk_users_email`, ...) and indexes on the foreign keys.
  - `spring.jpa.hibernate.ddl-auto=validate` makes the application refuse to start if an entity
    and a table do not match.
- **The entities never leave the service layer.** Controllers receive and return **DTOs** (`dto/...`),
  so the JSON and the pages never expose a password hash or trigger lazy loading.
  `spring.jpa.open-in-view=false` enforces this: lazy associations must be read inside a transaction in the service.

### Spring Data JPA — repositories

Each entity has a repository in `dao` that extends `JpaRepository<Entity, Long>`. That alone gives
`save`, `findById`, `findAll`, `delete`, `count`, ... with no code. On top of that, we used three kinds of queries.

**1. Derived queries.** Spring Data writes the SQL from the method name:

```java
public interface DocumentRepository extends JpaRepository<Document, Long> {

    List<Document> findByOwnerId(Long ownerId);                        // WHERE owner_id = ?
    Optional<Document> findByIdAndOwnerId(Long id, Long ownerId);      // used everywhere: ownership check
    List<Document> findByOwnerIdAndStatus(Long ownerId, DocumentStatus status);
    long countByOwnerIdAndStatus(Long ownerId, DocumentStatus status); // SELECT count(*) ...
    boolean existsByIdAndOwnerId(Long id, Long ownerId);
    List<Document> findTop5ByOwnerIdOrderByUploadedAtDesc(Long ownerId);
}
```

Other examples:
- `UserRepository.findByUsername` and `existsByEmail`;
- `CollectionRepository.findByDocumentsId`, which goes through the many-to-many join table;
- `ProcessingJobRepository.findTop10ByStatusOrderByCreatedAtAsc`, the scheduler's queue;
- `ProcessingJobRepository.countByDocumentOwnerId`, which follows `job.document.owner`.

**Security rule in the data layer:** every read or change of a user's data goes through a
`...AndOwnerId` / `...AndUserId` method. Another user's id simply finds nothing, and the service answers
"not found" (404), so the application does not even reveal that the item exists.

**2. Pagination and sorting.** Adding a `Pageable` parameter makes Spring Data add `ORDER BY ... LIMIT ... OFFSET ...`
and run a second `count` query:

```java
Page<Document> findByOwnerId(Long ownerId, Pageable pageable);
Page<Conversation> findByUserIdAndTitleContainingIgnoreCase(Long userId, String title, Pageable pageable);
```
```java
// in the controller: page 2, 12 per page, newest first (id breaks ties between equal dates)
PageRequest.of(2, 12, Sort.by(Sort.Direction.DESC, "uploadedAt").and(Sort.by(Sort.Direction.DESC, "id")));
```

**3. A native query** where JPQL cannot express what we need: the similarity search uses the pgvector
operator `<=>` (cosine distance) and returns an interface projection (`ChunkSearchRow`) instead of entities:

```java
@Query(value = """
        SELECT c.id AS "chunkId", d.id AS "documentId", d.title AS "documentTitle",
               c.chunk_index AS "chunkIndex", c.content AS "content",
               1 - (c.embedding <=> CAST(:query AS vector)) AS "score"
        FROM document_chunks c JOIN documents d ON d.id = c.document_id
        WHERE d.owner_id = :ownerId AND d.status = 'INDEXED'
          AND (CAST(:collectionId AS bigint) IS NULL
               OR c.document_id IN (SELECT cd.document_id FROM collection_documents cd
                                    WHERE cd.collection_id = :collectionId))
        ORDER BY c.embedding <=> CAST(:query AS vector)
        LIMIT :limit
        """, nativeQuery = true)
List<ChunkSearchRow> findNearest(@Param("query") String query, @Param("ownerId") Long ownerId,
                                 @Param("collectionId") Long collectionId, @Param("limit") int limit);
```

**Transactions** are declared on the services, not on the repositories:
- `@Transactional` on methods that write;
- `@Transactional(readOnly = true)` on methods that read lazy associations.

One case needed more care. Asking a question calls the language model, which can take several seconds.
So `ConversationServiceImpl` uses a `TransactionTemplate` instead:
1. a short transaction reads the history;
2. the model is called **outside** any transaction, so no database connection is held while waiting;
3. a second short transaction saves the answer.

### Spring MVC

The application has two kinds of controllers in `web/controller`.

**Page controllers (`@Controller`)** return the name of a Thymeleaf template:

```java
@GetMapping("/documents")
public String documentsPage(@RequestParam(name = "page", defaultValue = "0") int page,
                            @AuthenticationPrincipal CustomUserDetails userDetails,   // the logged-in user
                            Model model) {
    ...
    model.addAttribute("documents", documentsPage.getContent());
    return "documents";                                    // templates/documents.html
}
```

They follow the **Post/Redirect/Get** pattern. A form is sent with `POST`, the controller validates it
and calls the service, then answers with a redirect. The message for the next page goes in a **flash attribute**,
so reloading the page never sends the form twice:

```java
@PostMapping("/documents/{documentId}/rename")
public String renameDocument(@PathVariable Long documentId,
                             @Valid @ModelAttribute DocumentUpdateDTO documentUpdateDTO,
                             BindingResult bindingResult,
                             @AuthenticationPrincipal CustomUserDetails userDetails,
                             RedirectAttributes redirectAttributes) {
    if (bindingResult.hasErrors()) {
        redirectAttributes.addFlashAttribute("errorMessage", "The title must be between 1 and 255 characters.");
        return "redirect:/documents/" + documentId;
    }
    ...
    redirectAttributes.addFlashAttribute("successMessage", "Document renamed.");
    return "redirect:/documents/" + documentId;
}
```

- **Shared page data:** `SidebarModelAdvice` is a `@ControllerAdvice` with a `@ModelAttribute` method.
  It adds the user's collections (shown in the sidebar) to the model of every page controller.
- **Pages that return JSON:** the assistant page calls JSON endpoints in the same controller (`@ResponseBody`)
  with `fetch`, so the chat updates without reloading the page.
- **File responses:** `GET /documents/{id}/file` returns a `ResponseEntity<Resource>`. It is shown inline for PDF and
  text, and sent as an attachment for Word files or with `?download=true`. It also sets the `Content-Type`,
  `Content-Disposition`, `Cache-Control: private, no-store` and `X-Content-Type-Options: nosniff` headers.

**REST controllers (`@RestController`, under `/api`)** return DTOs, which Jackson converts to JSON.
They use `@GetMapping` / `@PostMapping` / `@PutMapping` / `@DeleteMapping` and `@PathVariable`,
`@RequestParam` and `@RequestBody`. They also set the HTTP status: `201 Created` for a new resource,
`204 No Content` after a delete, and `202 Accepted` for a reprocess, which runs later in the background.

**Validation (Bean Validation):**
- The DTOs carry the rules, for example `RegisterRequestDTO`:
  `@NotBlank`, `@Email`, and `@Size(min = 8)` on the password.
- Others: `@Size(max = 255)` on titles, and `@Min` / `@Max` on the search limit.
- `@Valid` triggers the checks. On a page, the errors go to `BindingResult` and are shown next to the fields
  (`th:errors`). On the API, they produce a `400 Bad Request`.

**Error handling:**
- **Business exceptions** live in `web/exception`, for example `DocumentNotFoundException`, `InvalidFileException`
  and `UsernameAlreadyExistsException`.
- **On the API**, `GlobalExceptionHandler` (`@RestControllerAdvice` + `@ExceptionHandler`) turns each one into the
  right status code (404, 409, 400, 413, 502, ...).
- **On pages**, the controllers catch them and show a flash message.
- **Any other error** is shown by Spring Boot with our templates `error/404.html`, `403`, `413`, `4xx` and `500`,
  without technical details.

**Thymeleaf:**
- **Fragments** are shared by all pages: `head`, `sidebar`, `navbar`, `flash`, `doc-card`, `pagination`, `error-page`.
- **`th:text`** escapes the HTML, so document titles typed by users cannot inject scripts.
- **`th:action`** adds the CSRF token to every form automatically.

### Spring Security

`SecurityConfig` defines **two filter chains**, because a browser and an API client do not authenticate the same way:

| | Chain 1: REST API (`/api/**`) | Chain 2: web pages (everything else) |
|---|---|---|
| Who uses it | Postman, other programs | The browser |
| Authentication | **JWT** in the `Authorization: Bearer ...` header | **Login form** (`formLogin`) and a session cookie |
| Session | `STATELESS`: none | Created at login, destroyed at logout |
| CSRF protection | Disabled (no cookie, so no CSRF risk) | **Enabled**: every form carries a token |
| Not logged in | `401` with a JSON body | Redirect to `/login` |
| Public URLs | `/api/auth/**` | `/login`, `/register`, `/css/**`, `/js/**` |

```java
@Bean @Order(1)
public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http) throws Exception {
    http.securityMatcher("/api/**")
        .csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/**").permitAll()
                .anyRequest().authenticated())
        .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
    return http.build();
}

@Bean @Order(2)
public SecurityFilterChain webSecurityFilterChain(HttpSecurity http) throws Exception {
    http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/login", "/register", "/css/**", "/js/**", "/images/**").permitAll()
                .anyRequest().authenticated())
        .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/dashboard", true).failureUrl("/login?error"))
        .logout(logout -> logout.logoutUrl("/logout").invalidateHttpSession(true).deleteCookies("JSESSIONID"));
    return http.build();
}
```

The pieces:

- **Users come from the database.**
  - `CustomUserDetailsService` implements `UserDetailsService` and loads the user with `UserRepository.findByUsername`.
  - `CustomUserDetails` wraps our `User` entity and turns its roles into Spring authorities (`ROLE_USER`).
  - Controllers get the logged-in user with `@AuthenticationPrincipal CustomUserDetails` and pass
    `userDetails.getId()` to the services. **The user id never comes from the request.**
- **Passwords** are hashed with `BCryptPasswordEncoder`, never stored in clear. Registration refuses an existing
  username or email, and changing the password requires the current one.
- **JWT:**
  - `JwtService` signs tokens with HMAC-SHA using the Base64 key in `JWT_SECRET`. They are valid for 1 hour.
  - `JwtAuthenticationFilter` (a `OncePerRequestFilter`) reads the `Bearer` header, checks the signature and the
    expiry, loads the user and puts it in the `SecurityContext`.
  - The filter is registered only in the API chain (its automatic servlet registration is disabled with a
    `FilterRegistrationBean`), so it never runs for the pages.
- **Roles:** `RoleDataInitializer` creates `ROLE_USER` at startup, and each new account gets it.
  `ROLE_ADMIN` exists in the model for a future administration part, which is not in this version.
- **Data isolation:** authorization is per object, not only per URL. Every query is filtered by the owner
  (see the repositories above), and the tests check that one user can never read, change or delete another
  user's documents, collections or conversations.
- **Other protections:**
  - Uploaded files are stored outside the web folder, under random names. The path is checked to stay inside
    the storage folder.
  - Frames are allowed only from the same site (`frameOptions(sameOrigin)`) so the document viewer works,
    while other sites cannot embed the application.

---

## Installation

### Prerequisites

- **Java 17** or newer (`java -version`)
- **Docker Desktop**, running (for the database, and for the tests)
- An API key for the language model: a free **Groq** key from <https://console.groq.com/keys>
  (or Ollama installed locally, see [Choosing the language model](#choosing-the-language-model))

Maven is not needed: the project includes the Maven wrapper (`mvnw` / `mvnw.cmd`).

### 1. Get the code

```bash
git clone https://github.com/karimelghmari-etu/DocuMind.git
cd DocuMind
```

### 2. Start the database

The database runs in Docker. Its password is read from a `.env` file next to `docker-compose.yml`
(this file is ignored by Git, never commit it):

```bash
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
# then edit .env and choose a password:  DB_PASSWORD=your-password
docker compose up -d
```

This starts PostgreSQL 17 with pgvector on **port 5433** (5433 instead of 5432 so it does not
conflict with a PostgreSQL already installed on the computer). The data is kept in the Docker volume
`documind-pgdata`.

**Database script:** there is nothing to run by hand. When the application starts, **Flyway** creates
and updates the schema from the migration files in `src/main/resources/db/migration`
(`V1__init_schema.sql` to `V5__drop_hnsw_index.sql`), including `CREATE EXTENSION vector`.

### 3. Set the environment variables

Spring Boot does not read the `.env` file, so the application needs these variables in its own environment:

| Variable | Required | Description |
|---|---|---|
| `DB_PASSWORD` | yes | The same password as in `.env` |
| `JWT_SECRET` | yes | A random key, **Base64**, at least 32 bytes (see below) |
| `GROQ_API_KEY` | yes, with the default provider | Your Groq API key |
| `ANTHROPIC_API_KEY` | only with `app.llm.provider=claude` | Your Anthropic API key |
| `DB_URL`, `DB_USERNAME` | no | Default: `jdbc:postgresql://localhost:5433/documind` and `documind` |

Generate a `JWT_SECRET`:

```bash
openssl rand -base64 32
```
```powershell
# Windows PowerShell
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

**In IntelliJ IDEA:** Run → Edit Configurations → `DocuMindApplication` → Environment variables, then paste
`DB_PASSWORD=...;JWT_SECRET=...;GROQ_API_KEY=...`

**In a terminal**, for the current session:

```powershell
# Windows PowerShell
$env:DB_PASSWORD="..."; $env:JWT_SECRET="..."; $env:GROQ_API_KEY="..."
```
```bash
# Linux / macOS / Git Bash
export DB_PASSWORD="..." JWT_SECRET="..." GROQ_API_KEY="..."
```

## Running the application

```bash
./mvnw spring-boot:run        # Windows: .\mvnw.cmd spring-boot:run
```

Or run `DocuMindApplication` from IntelliJ.

Open **<http://localhost:8081>**, create an account with **Create an account**, then:

1. **Documents** → upload a PDF. Its status goes from *Pending* to *Processing* to *Indexed*
   (the scheduler checks every 5 seconds; a large PDF takes a little longer).
2. **Collections** → create a collection and add documents to it (optional).
3. **Assistant** → ask a question, about all documents or about one collection.
   Click a citation to see the passage, and *Open document* to read it in context.

Uploaded files are stored in the `uploads/` folder (ignored by Git).

### Choosing the language model

In `src/main/resources/application.properties`:

```properties
app.llm.provider=groq      # groq (default) | ollama | claude
```

- **groq** — needs `GROQ_API_KEY`. Model: `app.llm.groq.model`.
- **ollama** — free and offline. Install [Ollama](https://ollama.com), run `ollama pull qwen2.5:7b-instruct`,
  keep Ollama running. No key needed.
- **claude** — needs `ANTHROPIC_API_KEY`. Model: `app.llm.claude.model`.

Other settings in the same file: chunk size and overlap (`app.chunking.*`), number of passages sent to the
model and minimum similarity (`app.rag.top-k`, `app.rag.min-score`), maximum upload size
(`spring.servlet.multipart.max-file-size`).

## Running the tests

Docker must be running: the tests start their own PostgreSQL + pgvector container with Testcontainers,
apply the same Flyway migrations, and use a fake language model, so **no API key and no environment
variable are needed**.

```bash
./mvnw test                   # Windows: .\mvnw.cmd test
```

The 6 tests marked *skipped* call a real language model. They run only when `GROQ_API_KEY` or
`ANTHROPIC_API_KEY` is set, or for Ollama when `RUN_OLLAMA_TESTS=true` and Ollama is running.

## REST API

The web pages use the session. The REST API under `/api` uses a JWT token:
`POST /api/auth/login` returns a token, then send it as `Authorization: Bearer <token>`.

| Method and path | Description |
|---|---|
| `POST /api/auth/register`, `POST /api/auth/login` | Create an account, get a token |
| `GET/POST /api/documents`, `GET/PUT/DELETE /api/documents/{id}` | Documents (upload is `multipart/form-data`) |
| `GET /api/documents/{id}/status`, `POST /api/documents/{id}/reprocess` | Indexing status, retry |
| `GET/POST /api/collections`, `GET/PUT/DELETE /api/collections/{id}` | Collections |
| `POST/DELETE /api/collections/{id}/documents/{documentId}` | Add or remove a document |
| `GET/POST /api/conversations`, `GET/DELETE /api/conversations/{id}` | Conversations (`{"collectionId": 5}` to limit one to a collection) |
| `POST /api/conversations/{id}/messages` | Ask a question, get the answer and its sources |
| `GET /api/search?q=...` | Semantic search in your documents |

A ready-to-use **Postman** collection is in `postman/DocuMind.postman_collection.json`
(variable `baseUrl` = `http://localhost:8081`; it logs in and stores the token automatically).

## Troubleshooting

- **`password authentication failed` or `role "documind" does not exist`:** the app is talking to another
  PostgreSQL. Check that the Docker container is running (`docker ps`, name `documind-postgres`) and that
  `DB_URL` uses port **5433**.
- **`Could not resolve placeholder 'JWT_SECRET'`** (or `GROQ_API_KEY`, `DB_PASSWORD`): the variable is not
  set in the environment of the application, see step 3.
- **Tests fail with `Could not find a valid Docker environment`:** start Docker Desktop.
- **A document stays *Failed*:** the file may be scanned images without text, or damaged. Use *Reprocess*
  after fixing it, or upload another file.
- **Reset the database completely:** `docker compose down -v` (deletes all data), then `docker compose up -d`.

## Authors

- Ziyad Ouarrad
- Karim Elghmari
