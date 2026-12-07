package com.graphrag.reviewer.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepoRefTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://github.com/Acme/shop-api", "https://github.com/Acme/shop-api.git", "http://www.github.com/Acme/shop-api/",
            "github.com/Acme/shop-api", "Acme/shop-api", "https://github.com/Acme/shop-api#readme"})
    void parsesSupportedForms(String input) {
        GitHubRepoRef ref = GitHubRepoRef.parse(input);

        assertThat(ref.owner()).isEqualTo("Acme");
        assertThat(ref.name()).isEqualTo("shop-api");
        assertThat(ref.repositoryId()).isEqualTo("acme~shop-api");
        assertThat(ref.htmlUrl()).isEqualTo("https://github.com/Acme/shop-api");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "https://gitlab.com/a/b", "a/b/c", "-bad/name", "owner/..", "https://github.com/a",
            "git@github.com:a/b.git", "owner/na me"})
    void rejectsInvalidInput(String input) {
        assertThatThrownBy(() -> GitHubRepoRef.parse(input)).isInstanceOf(IllegalArgumentException.class);
    }
}
