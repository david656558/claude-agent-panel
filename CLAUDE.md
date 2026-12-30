# Claude Agent Panel

A plugin for JetBrains IDEs, written in Kotlin, with a panel in HTML, CSS and JavaScript (`src/main/resources/panel`).

## Git

- Work on `main` only. Do not open new branches, release branches or pull requests, also not for a new version.
- Commit every finished change to `main` and push it to `origin/main`.
- Before you start, run `git fetch` and `git status`. If another branch has commits that `main` does not have, say so.
- Never force-push `main`. If the push is refused, fetch, look at what is new there, and put your commits on top of it.
- This repository is public. Do not commit keys, certificates, tokens or personal data.

## Versions

- The version is `pluginVersion` in `gradle.properties`. Change it only for a release.
- Every release has a section in `CHANGELOG.md`, written for the people who use the plugin.
- The commit of a release is called `Claude Agent Panel <version>: <what is new>`.

## Checks

```
./gradlew test            # before every push
./gradlew verifyPlugin    # before a release
./gradlew buildPlugin     # the zip appears in build/distributions
```

The plugin supports IDEs from 2024.2 on and is built against 2025.2. Do not raise the versions of Kotlin, Java or the IDE in the build without checking the old IDEs.
