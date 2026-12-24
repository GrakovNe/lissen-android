# lissen-android

## GitHub access

- GitHub API operations (PRs, issues, releases, checks) go through the `gh` CLI, authenticated once with `gh auth login --web --git-protocol ssh`; push/pull stays on SSH.
- Do not use ad-hoc PATs, `GH_TOKEN` files, or `curl` against `api.github.com` with embedded tokens. If `gh auth status` fails, run the login above and stop — do not look for a token file.
