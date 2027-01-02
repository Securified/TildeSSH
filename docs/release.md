# Release process

GitHub builds the unsigned APK from each version tag and records its commit and
checksum in an attestation. Sign that exact APK with a key kept off GitHub, then
publish it with the build.

## 1. Prepare

- Set `versionCode` and `versionName` in `app/build.gradle.kts`.
- Use PR titles like `feat: add host search` or `fix: handle timeout`;
  releases generate their notes from merged PR titles.
- Commit, push and wait for CI.
- Test `./gradlew assembleStaging` on a device against a test server; R8 issues
  only show at runtime.

## 2. Tag

Review changes to `gradle/`, `*.gradle.kts` and `.github/` since the last
release. The signing process trusts this tag.

```bash
VERSION=1.0.0                                  # versionName
git tag -a "v$VERSION" -m "Carrot SSH $VERSION"
git push origin "v$VERSION"
```

The tag runs the **Release build** workflow, which builds the unsigned APK from a
clean checkout and creates its attestation. Neither job has the signing key.

## 3. Sign

Signing happens outside GitHub with the release key.

Before signing, confirm:

- the tag is the same commit locally and on GitHub;
- GitHub's build succeeded and its attestation matches the file, repository,
  workflow, tag and commit;
- the APK is `app.carrotssh` at the right version and isn't a debug build;
- after signing, the certificate matches the digest in the tagged README.

Create a draft release with the signed APK, the GitHub-built unsigned APK,
checksum and release notes. The unsigned copy is the artifact covered by the
attestation.

## 4. Test and publish

1. Review the draft release notes, generated from merged PR titles.
2. Install the signed APK from the draft on a phone and test against a server.
3. Publish. With immutable releases on, the files can't change afterwards.
4. Download the APK again and compare its SHA-256 with the published checksum. If
   it differs, delete the release.

## Verifying a release

The attestation covers the unsigned build, so verify that copy:

```bash
gh attestation verify "carrotssh-$VERSION-unsigned.apk" -R Securified/CarrotSSH \
  --signer-workflow Securified/CarrotSSH/.github/workflows/release.yml \
  --source-ref "refs/tags/v$VERSION" \
  --source-digest "$(git rev-parse "v$VERSION^{commit}")" \
  --deny-self-hosted-runners
```

The signed APK is trusted through its signing certificate:
`apksigner verify --print-certs` should show the certificate digest from the
README.
