> [!IMPORTANT]
> **This PR must target the `dev` branch.** `main` only moves on releases. If the base branch above says `main`, change it to `dev` (the base dropdown next to the PR title).

## Summary

<!-- What does this PR do? Link the issue it addresses if applicable. -->

Closes #

## Type of change

- [ ] Bug fix
- [ ] New feature
- [ ] Docs update
- [ ] Refactor / cleanup

## Testing

<!-- How did you test this? What scenarios did you verify? -->

- [ ] Tested against a real Traefik Manager instance
- [ ] Tested on a phone and a tablet if the change touches layout
- [ ] `./gradlew :app:testDebugUnitTest` passes

## Security

For a vulnerability that is not fixed yet, stop here and report it privately: see [SECURITY.md](https://github.com/chr0nzz/traefik-manager-mobile/security/policy).

- [ ] No secrets, tokens or keys in code, logs, responses or test data
- [ ] Secrets are masked, kept in secure storage and never in logs or saved screen state
- [ ] TLS and certificate checks are unchanged, or the change is explained
- [ ] Tested what happens when the server refuses the request
- [ ] Not applicable: the change cannot affect any of these

## Checklist

- [ ] PR targets the `dev` branch (never `main`)
- [ ] No `versionCode` or `versionName` change
- [ ] No commented-out code or debug statements left in
