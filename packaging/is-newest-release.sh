#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Meltype Contributors
#
# Exits 0 if <tag> is the newest of the published releases (v*) including prereleases, 1 if not, and 2 or more on errors.
# The prerelease channels (packages.yml's pre and the Homebrew cask meltype@pre) hold only one version, so they take only the newest:
# a release of an older line (1.8.1 after 1.9.0-pre.1) would otherwise move them back, and Homebrew installs any different version.
# Versions are compared as .deb versions with - replaced by ~ (1.9.0~pre.1 < 1.9.0), the same order as the packages.
# Usage: GH_TOKEN=... bash packaging/is-newest-release.sh <tag>
# Needs: gh, dpkg
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 <tag>" >&2
  exit 2
fi

tag="$1"
# Without dpkg every comparison would be false and any tag would look the newest.
for command in gh dpkg; do
  if ! command -v "$command" > /dev/null; then echo "$command is required." >&2; exit 2; fi
done
deb_version() {
  local version="${1#v}"
  echo "${version//-/\~}"
}
# Read the list first: a failure inside a process substitution would not stop the script, and the tag would look the newest.
# gh exits 1 on failure, which would read as "not the newest", so failures exit 2.
releases="$(gh release list --repo "${GITHUB_REPOSITORY:-meltype/Meltype}" --limit 1000 --exclude-drafts --json tagName --jq '.[].tagName | select(startswith("v"))')" || exit 2
newest="$tag"
while read -r release; do
  if dpkg --compare-versions "$(deb_version "$release")" gt "$(deb_version "$newest")"; then newest="$release"; fi
done <<< "$releases"

if [[ "$newest" != "$tag" ]]; then
  echo "$tag is not the newest release ($newest)." >&2
  exit 1
fi
