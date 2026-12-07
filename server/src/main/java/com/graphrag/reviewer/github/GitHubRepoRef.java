package com.graphrag.reviewer.github;

import com.graphrag.reviewer.graph.RepositoryNode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Owner and name of a GitHub repository, parsed from a URL or {@code owner/name}.
 *
 * <p>Only github.com repositories are accepted and both parts are checked against GitHub's own
 * character rules, so the values are safe to place into API paths and log lines.
 */
public record GitHubRepoRef(String owner, String name) {

    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern URL = Pattern.compile(
            "^(?:https?://)?(?:www\\.)?github\\.com/([^/\\s]+)/([^/\\s#?]+?)(?:\\.git)?/?(?:[#?].*)?$");
    private static final Pattern SHORT = Pattern.compile("^([^/\\s]+)/([^/\\s]+)$");

    public GitHubRepoRef {
        if (owner == null || !OWNER.matcher(owner).matches()) {
            throw new IllegalArgumentException("Invalid GitHub owner: " + owner);
        }
        if (name == null || !NAME.matcher(name).matches() || name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException("Invalid GitHub repository name: " + name);
        }
    }

    /** Parses {@code https://github.com/owner/name(.git)} or {@code owner/name}. */
    public static GitHubRepoRef parse(String input) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Repository URL is required");
        }
        String trimmed = input.trim();
        Matcher url = URL.matcher(trimmed);
        if (url.matches()) {
            return new GitHubRepoRef(url.group(1), url.group(2));
        }
        Matcher shortForm = SHORT.matcher(trimmed);
        if (!trimmed.contains(":") && shortForm.matches()) {
            return new GitHubRepoRef(shortForm.group(1), stripGit(shortForm.group(2)));
        }
        throw new IllegalArgumentException("Not a github.com repository URL: " + trimmed);
    }

    private static String stripGit(String name) {
        return name.endsWith(".git") ? name.substring(0, name.length() - 4) : name;
    }

    public String fullName() {
        return owner + "/" + name;
    }

    public String htmlUrl() {
        return "https://github.com/" + fullName();
    }

    /** Graph and database id of this repository, see {@link RepositoryNode#idFor}. */
    public String repositoryId() {
        return RepositoryNode.idFor(owner, name);
    }
}
