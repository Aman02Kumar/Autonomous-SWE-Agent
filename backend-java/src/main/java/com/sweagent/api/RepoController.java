package com.sweagent.api;

import com.sweagent.api.Dtos.ConnectRepoRequest;
import com.sweagent.api.Dtos.RepositoryResponse;
import com.sweagent.persistence.RepositoryRepository;
import com.sweagent.persistence.RepositoryEntity;
import com.sweagent.tools.GitHubTools;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/repos")
public class RepoController {

    /** Shown only before anything is connected, and flagged so it reads as a placeholder. */
    private static final List<RepositoryResponse> DEMO_REPOS = List.of(
            new RepositoryResponse("demo-project", "demo-project", "demo-org",
                    "demo-org/demo-project", "https://github.com/demo-org/demo-project",
                    "https://github.com/demo-org/demo-project.git", "main", "Python", true));

    private final RepositoryRepository repositoryRepository;
    private final GitHubTools gitHubTools;

    public RepoController(RepositoryRepository repositoryRepository, GitHubTools gitHubTools) {
        this.repositoryRepository = repositoryRepository;
        this.gitHubTools = gitHubTools;
    }

    @GetMapping
    public List<RepositoryResponse> list() {
        List<RepositoryEntity> connected = repositoryRepository.findAllByOrderByCreatedAtDesc();
        if (connected.isEmpty()) {
            return DEMO_REPOS;
        }
        return connected.stream().map(RepoController::toResponse).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RepositoryResponse connect(@Valid @RequestBody ConnectRepoRequest request) {
        String fullName = request.owner() + "/" + request.name();
        if (repositoryRepository.findByFullName(fullName).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, fullName + " is already connected");
        }

        Map<String, Object> info;
        try {
            info = gitHubTools.getRepo(request.owner(), request.name());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not reach GitHub for " + fullName + ": " + e.getMessage());
        }

        RepositoryEntity entity = new RepositoryEntity();
        entity.setId("repo_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));
        entity.setName(request.name());
        entity.setOwner(request.owner());
        entity.setFullName(fullName);
        entity.setUrl(str(info.get("html_url"), "https://github.com/" + fullName));
        entity.setCloneUrl(str(info.get("clone_url"), "https://github.com/" + fullName + ".git"));
        entity.setDefaultBranch(str(info.get("default_branch"), "main"));
        entity.setLanguage(info.get("language") == null ? null : String.valueOf(info.get("language")));

        return toResponse(repositoryRepository.save(entity));
    }

    @DeleteMapping("/{repoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@PathVariable String repoId) {
        RepositoryEntity entity = repositoryRepository.findById(repoId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
        repositoryRepository.delete(entity);
    }

    @GetMapping("/{owner}/{repo}/issues")
    public List<Map<String, Object>> issues(@PathVariable String owner, @PathVariable String repo) {
        try {
            return gitHubTools.listIssues(owner, repo);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not fetch issues: " + e.getMessage());
        }
    }

    private static RepositoryResponse toResponse(RepositoryEntity entity) {
        return new RepositoryResponse(entity.getId(), entity.getName(), entity.getOwner(),
                entity.getFullName(), entity.getUrl(), entity.getCloneUrl(),
                entity.getDefaultBranch(), entity.getLanguage(), false);
    }

    private static String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }
}
