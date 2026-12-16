#!/usr/bin/env bash
# Self-tests for native/tool (S0-GATES): every gate is run against a planted violation (it must fail, P9 style) and
# against a clean case (it must pass). Each case builds a throwaway git repository with a copy of native/tool, so
# nothing here touches this checkout's history or any remote. Needs bash, git and python3; no Gradle, no network.
#
#   native/tool/test/run_tests.sh [name filter]
#
# Secret-shaped values, private addresses and e-mail addresses are assembled at run time, so this file itself passes
# scan_push.sh.
set -uo pipefail
TOOL_SRC="$(cd "$(dirname "$0")/.." && pwd)"
filter="${1:-}"
pass=0 fail=0 failed=()
TMP_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/oc-tool-test.XXXXXX")"
trap 'rm -rf "$TMP_ROOT"' EXIT

# Private-looking values, built so no literal appears in this file.
P192="$((191 + 1)).$((84 * 2)).1.20"
P10="$((5 * 2)).4.5.6"
P172="$((86 * 2)).20.0.9"
P100="$((50 * 2)).101.2.3"
PLINK="$((169)).$((127 * 2)).3.4"
CIDR="$((5 * 2)).0.0.0/8"
EMU="$((5 * 2)).0.2.2"
ULA6="fd$(printf %x 122):115c:a1e0::1"
TSHOST="phone.tail1234.ts""$(printf '.%s' net)"
PUBLIC="8.8.4.4"
GMAIL="someone.private@$(printf 'gm%s' ail).com"
GHTOKEN="gh""p_$(printf 'a%.0s' {1..36})"
PEMKEY="-----BEGIN ""RSA PRIVATE KEY-----"
NOREPLY_ID="Test Bot <12345+bot@users.noreply.github.com>"

# new_repo: a repo with native/tool copied in and a base branch "native/main" with one commit.
new_repo() {
  local d="$TMP_ROOT/r$RANDOM$RANDOM"
  mkdir -p "$d/native" && cd "$d" || exit 1
  git init -q -b native/main .
  git config user.name "Test Bot"; git config user.email "12345+bot@users.noreply.github.com"
  git config commit.gpgsign false
  cp -r "$TOOL_SRC" native/tool
  rm -rf native/tool/test
  mkdir -p native/core/common native/ui/kit/src/androidHostTest android/app
  printf 'plugins { id("oc.kmp.library") }\n' >native/core/common/build.gradle.kts
  printf 'plugins {\n    id("oc.kmp.compose")\n    alias(libs.plugins.roborazzi)\n}\n' >native/ui/kit/build.gradle.kts
  echo flutter >android/app/Main.kt
  git add -A && git commit -q -m "chore(tool): base [skip ci]" -m "Base." -m "Co-Authored-By: $NOREPLY_ID"
  git checkout -q -b work
  echo "$d"
}

commit() { # commit <subject> <body> [trailers...]
  local args=(-m "$1") t
  [[ -n "$2" ]] && args+=(-m "$2")
  shift 2
  local tr=""
  for t in "$@"; do tr+="$t"$'\n'; done
  [[ -n "$tr" ]] && args+=(-m "${tr%$'\n'}")
  git add -A && git commit -q --allow-empty "${args[@]}"
}
GOOD_TRAILERS=("Co-Authored-By: $NOREPLY_ID" "Claude-Session: https://claude.ai/code/session_x")

# A stand-in for "java -jar detekt-cli.jar" (OC_DETEKT_CMD): a file containing DETEKT_BAD is a finding (exit 2, as
# detekt's max-issues), DETEKT_CONFIG_ERROR is detekt's invalid-config exit 3; --create-baseline writes one ID per bad
# file. Everything else passes.
FAKE_DETEKT="$TMP_ROOT/fake-detekt.sh"
cat >"$FAKE_DETEKT" <<'SH'
#!/usr/bin/env bash
input="" baseline="" create=0 report=""
while (($#)); do
  case "$1" in
    --input) input="$2"; shift 2 ;;
    --baseline) baseline="$2"; shift 2 ;;
    --create-baseline) create=1; shift ;;
    --report) [[ "$2" == txt:* ]] && report="${2#txt:}"; shift 2 ;;
    *) shift ;;
  esac
done
echo "fake detekt $input"
grep -rqs DETEKT_CONFIG_ERROR "$input" && exit 3
if grep -rqs DETEKT_FIND "$input"; then  # one finding per "DETEKT_FIND <name>", signed File.kt$Cls$<name>, no baseline read
  for f in $(grep -rls DETEKT_FIND "$input" | sort); do
    for n in $(grep -oh 'DETEKT_FIND [A-Za-z]*' "$f" | cut -d' ' -f2); do
      echo "Fake - [x] at $f:1:1 - Signature=$(basename "$f")\$Cls\$$n" >>"$report"
    done
  done
  exit 2
fi
bad="$(grep -rls DETEKT_BAD "$input" | sort)"
if ((create)); then
  { echo '<SmellBaseline><CurrentIssues>'; for f in $bad; do echo "<ID>Fake:$(basename "$f")</ID>"; done
    echo '</CurrentIssues></SmellBaseline>'; } >"$baseline"
  exit 0
fi
new=0
for f in $bad; do grep -qs "<ID>Fake:$(basename "$f")</ID>" "$baseline" || { echo "Fake - [bad] at $f:1:1" >>"$report"; new=1; }; done
((new)) && exit 2 || exit 0
SH
chmod +x "$FAKE_DETEKT"

# expect <name> <exit code> <cmd...>  (output saved; shown on failure)
expect() {
  local name="$1" want="$2"; shift 2
  [[ -n "$filter" && "$name" != *"$filter"* ]] && return 0
  local out rc
  out="$("$@" 2>&1)"; rc=$?
  if [[ "$rc" == "$want" ]]; then pass=$((pass + 1)); echo "ok   $name"
  else fail=$((fail + 1)); failed+=("$name"); echo "FAIL $name (exit $rc, want $want)"; sed 's/^/     | /' <<<"$out" | tail -15; fi
  LAST_OUT="$out"
}
expect_out() { # expect_out <name> <grep -E pattern>  (on the last expect's output)
  local name="$1"
  [[ -n "$filter" && "$name" != *"$filter"* ]] && return 0
  if grep -qE -- "$2" <<<"$LAST_OUT"; then pass=$((pass + 1)); echo "ok   $name"
  else fail=$((fail + 1)); failed+=("$name"); echo "FAIL $name (output lacks /$2/)"; sed 's/^/     | /' <<<"$LAST_OUT" | tail -10; fi
}
expect_no_out() {
  local name="$1"
  [[ -n "$filter" && "$name" != *"$filter"* ]] && return 0
  if grep -qF -- "$2" <<<"$LAST_OUT"; then fail=$((fail + 1)); failed+=("$name"); echo "FAIL $name (output shows a value it must mask)"
  else pass=$((pass + 1)); echo "ok   $name"; fi
}

# ------------------------------------------------------------------------------------------------ check_write_set.sh
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p native/tool/x && echo a >native/tool/x/a.sh && commit "build(tool): a [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "write-set: a change inside passes" 0 native/tool/check_write_set.sh --globs 'native/tool/**'
echo b >native/core/common/B.kt
expect "write-set: an untracked file outside fails" 1 native/tool/check_write_set.sh --globs 'native/tool/**'
expect_out "write-set: names the outside path" '^OUTSIDE: native/core/common/B.kt$'
expect "write-set: --also widens the set" 0 native/tool/check_write_set.sh --globs 'native/tool/**' --also 'native/core/**/*.kt'
rm native/core/common/B.kt
echo f >>android/app/Main.kt
expect "write-set: the Flutter android/ tree is not native/android/**" 1 native/tool/check_write_set.sh --globs 'native/android/**, native/tool/**'
git checkout -q android/app/Main.kt
cat >brief.md <<'EOF'
# Brief: native/s0-gates
Write set: `native/tool/**`, `native/{core,ui}/*/build.gradle.kts` (scripts only)   Single-owner modules you may NOT edit: :ui:kit
EOF
echo z >>native/ui/kit/build.gradle.kts
expect "write-set: brief parsing with backticks, braces and notes" 0 native/tool/check_write_set.sh brief.md --also brief.md
git rm -q --cached native/tool/x/a.sh >/dev/null; rm -f native/tool/x/a.sh
expect "write-set: a deletion outside the set fails" 1 native/tool/check_write_set.sh --globs 'native/ui/**' --also brief.md
expect "write-set: unknown base cannot check (2)" 2 native/tool/check_write_set.sh --globs 'x/**' --base no/such/ref
expect "write-set: a brief without a write set cannot check (2)" 2 native/tool/check_write_set.sh README.missing

# -------------------------------------------------------------------------------------------------- check_commits.sh
R="$(new_repo)"; cd "$R" || exit 1
commit "feat(engine-delivery): a marker stops a second send [skip ci]" "After a crash the queue sent the prompt again." \
  "Behaviors: B-STATE-018, B-STATE-019" "Change-Class: fix" "${GOOD_TRAILERS[@]}"
expect "commits: a well-formed commit passes" 0 native/tool/check_commits.sh native/main
for case in \
  "missing-skip|feat(core-common): no marker|Body.|ok|missing .\\[skip ci\\]" \
  "bad-type|feature(core-common): wrong type [skip ci]|Body.|ok|subject must be type" \
  "scope-colon|feat(:core:common): raw module path [skip ci]|Body.|ok|subject must be type" \
  "no-body|fix(core-common): nothing said [skip ci]||ok|no body" \
  "long|fix(core-common): $(printf 'word %.0s' {1..14})[skip ci]|Body.|ok|characters before .skip ci." \
  "no-coauthor|fix(core-common): no trailers [skip ci]|Body.|none|trailer block" \
  "bad-behaviors|fix(core-common): bad ids [skip ci]|Body.|behaviors|Behaviors trailer" \
  "bad-change-class|fix(core-common): bad class [skip ci]|Body.|class|Change-Class must be"; do
  IFS='|' read -r name subj body tr why <<<"$case"
  R="$(new_repo)"; cd "$R" || exit 1; echo "$name" >native/core/common/F.kt
  case "$tr" in
    ok) commit "$subj" "$body" "${GOOD_TRAILERS[@]}" ;;
    none) commit "$subj" "$body" ;;
    behaviors) commit "$subj" "$body" "Behaviors: STATE-18" "${GOOD_TRAILERS[@]}" ;;
    class) commit "$subj" "$body" "Change-Class: minor" "${GOOD_TRAILERS[@]}" ;;
  esac
  expect "commits: planted $name fails" 1 native/tool/check_commits.sh native/main
  expect_out "commits: planted $name fails for its own reason" "$why"
done
R="$(new_repo)"; cd "$R" || exit 1; mkdir -p docs && echo d >docs/x.md
commit "docs(tool): a docs change [skip ci]" "Explains the ladder." "Change-Class: feature" "${GOOD_TRAILERS[@]}"
expect "commits: Change-Class on a docs-only commit fails" 1 native/tool/check_commits.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; git checkout -q -b side native/main; echo s >native/s.txt
commit "chore(tool): side [skip ci]" "Side." "${GOOD_TRAILERS[@]}"; git checkout -q work
git merge -q --no-ff side -m "merge: side into work [skip ci]"
expect "commits: merge commits need only [skip ci]" 0 native/tool/check_commits.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; printf 'versionName=3.0.2\nversionCode=10140\n' >native/version.properties
commit "build(release): native 3.0.2+10140" "Takes versionCode 10140 for the public-lineage fix-forward release." "Release-Tag: v3.0.2+10140"
expect "commits: the release script's bump commit is accepted" 0 native/tool/check_commits.sh native/main
expect_out "commits: the bump is named as accepted" "release script's own bump commit \\(Release-Tag v3.0.2\\+10140\\): accepted"
R="$(new_repo)"; cd "$R" || exit 1; printf 'versionName=3.0.2\nversionCode=10140\n' >native/version.properties
commit "build(release): native 3.0.2+10140" "Takes versionCode 10140." "Release-Tag: v3.0.2+10150"
expect "commits: a bump whose Release-Tag names another version fails" 1 native/tool/check_commits.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; printf 'versionName=3.0.2\n' >native/version.properties; echo x >native/core/common/F.kt
commit "build(release): native 3.0.2+10140" "Takes versionCode 10140." "Release-Tag: v3.0.2+10140"
expect "commits: a bump-shaped commit that changes other files fails" 1 native/tool/check_commits.sh native/main
printf 'fix(core-common): x\n\nBody.\n\nCo-Authored-By: %s\n' "$NOREPLY_ID" >"$TMP_ROOT/msg"
expect "commits: message mode refuses a missing [skip ci]" 1 native/tool/check_commits.sh --message-file "$TMP_ROOT/msg"

# ------------------------------------------------------------------------------------------------------ scan_push.sh
R="$(new_repo)"; cd "$R" || exit 1; echo 'val host = "localhost"' >native/core/common/A.kt
commit "fix(core-common): clean [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: a clean branch passes" 0 native/tool/scan_push.sh native/main
for case in "rfc1918-192|$P192" "rfc1918-10|$P10" "rfc1918-172|$P172" "tailnet-100.64|$P100" "link-local|$PLINK" \
  "ipv6-ula|$ULA6" "personal-email|$GMAIL" "github-token|$GHTOKEN" "pem-key|$PEMKEY" \
  "ts-net-host|$TSHOST"; do
  name="${case%%|*}" value="${case#*|}"
  R="$(new_repo)"; cd "$R" || exit 1; printf 'val x = "%s"\n' "$value" >native/core/common/A.kt
  commit "fix(core-common): plant $name [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
  expect "scan: planted $name blocks" 1 native/tool/scan_push.sh native/main
  expect_out "scan: planted $name is a hit on the added line" "HIT .* native/core/common/A.kt:1 "
  [[ "$name" == github-token || "$name" == personal-email || "$name" == rfc1918-192 ]] &&
    expect_no_out "scan: $name is masked in the output" "$value"
done
R="$(new_repo)"; cd "$R" || exit 1; printf 'range "%s", emulator "%s", public "%s", version "1.10.2.3"\n' "$CIDR" "$EMU" "$PUBLIC" >native/a.txt
commit "fix(core-common): ranges [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: CIDR ranges, the allow-listed emulator alias and public addresses pass" 0 native/tool/scan_push.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; mkdir -p native/fx; printf 'k = "%s"\nimport x.y.internal.Foo\nhost "%s"\n' "$GHTOKEN" "$CIDR" >native/fx/RedactorTest.kt
echo '@path native/fx/RedactorTest.kt github-token  # canary fixture' >>native/tool/scan_push.allow
commit "test(core-common): canary [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: an @path allow, a package named internal and a canonical range pass" 0 native/tool/scan_push.sh native/main
printf 'k = "%s"\n' "$PEMKEY" >>native/fx/RedactorTest.kt; commit "test(core-common): more [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: an @path allow covers only its rule" 1 native/tool/scan_push.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; printf 'k = "%s"\n' "$GHTOKEN" >native/a.txt
commit "fix(core-common): add [skip ci]" "Body." "${GOOD_TRAILERS[@]}"; rm native/a.txt
commit "fix(core-common): remove [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: a secret added then removed still blocks (history is pushed)" 1 native/tool/scan_push.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; echo "storePassword=x" >native/key.properties
commit "fix(core-common): keys [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: a key.properties file blocks" 1 native/tool/scan_push.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; echo ok >native/a.txt
git -c user.email="$GMAIL" commit -q -am x --allow-empty -m "fix(core-common): author [skip ci]" 2>/dev/null || { git add -A; git -c user.email="$GMAIL" commit -q -m "fix(core-common): author [skip ci]"; }
expect "scan: a non-noreply author blocks" 1 native/tool/scan_push.sh native/main
expect_out "scan: names the author rule" 'non-noreply-author'
R="$(new_repo)"; cd "$R" || exit 1; echo "owner: me@corp.example.org" >native/a.txt
commit "fix(core-common): watched [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: an address in OC_SCAN_EMAILS blocks" 1 env OC_SCAN_EMAILS="me@corp.example.org" native/tool/scan_push.sh native/main
R="$(new_repo)"; cd "$R" || exit 1; printf 'host %s\n' "$P10" >native/a.txt
commit "fix(core-common): plant [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
git init -q --bare "$R/remote.git"; git remote add t "$R/remote.git"; git push -q t native/main 2>/dev/null
expect "scan: --push with a hit blocks" 1 native/tool/scan_push.sh --push t work:refs/heads/work
expect "scan: --push blocked leaves the remote without the branch" 1 git --git-dir="$R/remote.git" rev-parse --verify -q refs/heads/work
git reset -q --hard HEAD~1; echo clean >native/a.txt; commit "fix(core-common): clean [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "scan: --push when clean pushes" 0 native/tool/scan_push.sh --push t work:refs/heads/work
expect "scan: the clean push reached the remote" 0 git --git-dir="$R/remote.git" rev-parse --verify -q refs/heads/work
printf 'diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -1,0 +1,1 @@\n+%s\n' "$P192" >"$TMP_ROOT/p.diff"
expect "scan: --diff-file mode blocks" 1 native/tool/scan_push.sh --diff-file "$TMP_ROOT/p.diff"

# -------------------------------------------------------------------------------------------------- snapshot_push.sh
R="$(new_repo)"; cd "$R" || exit 1; echo "native work" >native/w.txt; commit "feat(core-common): work [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
git init -q --bare "$R/gh.git"; git remote add gh "$R/gh.git"
git checkout -q --orphan ghmaster; git rm -rqf . >/dev/null; echo "snapshot history" >README; git add README
git commit -q -m "snapshot: old [skip ci]"; git push -q gh ghmaster:master 2>/dev/null; git fetch -q gh; git checkout -q work
export OC_SNAPSHOT_IDENT="$NOREPLY_ID"
expect "snapshot: a dry run is tree-equal and clean" 0 native/tool/snapshot_push.sh --source work --onto gh/master --remote gh --dry-run
expect_out "snapshot: reports tree equality" '^tree-equal: yes'
expect "snapshot: pushes the snapshot branch" 0 native/tool/snapshot_push.sh --source work --onto gh/master --remote gh --name snapshot/t
S="$(git --git-dir="$R/gh.git" rev-parse snapshot/t)"
expect "snapshot: the pushed tree equals the source tree" 0 test "$(git --git-dir="$R/gh.git" rev-parse "$S^{tree}")" = "$(git rev-parse 'work^{tree}')"
expect "snapshot: the parent is the GitHub branch" 0 test "$(git --git-dir="$R/gh.git" rev-parse "$S^")" = "$(git rev-parse gh/master)"
expect "snapshot: author and committer are no-reply" 0 test "$(git --git-dir="$R/gh.git" log -1 --format='%ae %ce' "$S")" = "12345+bot@users.noreply.github.com 12345+bot@users.noreply.github.com"
expect "snapshot: a work snapshot to master is refused" 2 native/tool/snapshot_push.sh --source work --onto gh/master --remote gh --name master
expect "snapshot: a personal identity is refused" 2 env OC_SNAPSHOT_IDENT="X <$GMAIL>" native/tool/snapshot_push.sh --source work --onto gh/master --remote gh --dry-run
printf 'release: bridge [skip ci]\n\nChange-Class: feature\n' >"$TMP_ROOT/rel.txt"
expect "snapshot: release without --go only prints" 0 native/tool/snapshot_push.sh --release --candidate work --message-file "$TMP_ROOT/rel.txt" --onto gh/master --remote gh
expect "snapshot: release --go without OC_OWNER_GO is refused" 2 native/tool/snapshot_push.sh --release --candidate work --message-file "$TMP_ROOT/rel.txt" --onto gh/master --remote gh --go
expect "snapshot: master untouched by the refused release" 0 test "$(git --git-dir="$R/gh.git" rev-parse master)" = "$(git rev-parse gh/master)"
printf 'release: bridge [skip ci]\n' >"$TMP_ROOT/rel2.txt"
expect "snapshot: a release message without Change-Class is refused" 2 native/tool/snapshot_push.sh --release --candidate work --message-file "$TMP_ROOT/rel2.txt" --onto gh/master --remote gh
printf 'lan %s\n' "$P192" >native/w.txt; commit "feat(core-common): leak [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "snapshot: a private address in the tree blocks the push" 1 native/tool/snapshot_push.sh --source work --onto gh/master --remote gh --name snapshot/leak
expect "snapshot: the blocked snapshot was not pushed" 1 git --git-dir="$R/gh.git" rev-parse --verify -q refs/heads/snapshot/leak
unset OC_SNAPSHOT_IDENT

# ---------------------------------------------------------------------------------------------------- twin_check.sh
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p android/app/src && echo "class A" >android/app/src/A.kt && commit "chore(tool): flutter A [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
A="$(git rev-parse --short HEAD)"
mkdir -p native/android/linux && cp android/app/src/A.kt native/android/linux/A.kt
twins() { printf '| Native path | Flutter source path | Source commit at copy | Last synced Flutter commit | Native owner |\n|---|---|---|---|---|\n| native/android/linux/A.kt | android/app/src/A.kt | %s | %s | S runtime |\n' "$1" "$2" >native/TWINS.md; }
twins "$A" "$A"; commit "chore(tool): twin [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
expect "twins: an in-sync twin passes" 0 native/tool/twin_check.sh --verify-copy
echo "class A2" >android/app/src/A.kt; commit "fix(tool): flutter fix [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
B="$(git rev-parse --short HEAD)"
expect "twins: a Flutter commit since last synced is drift" 1 native/tool/twin_check.sh
expect_out "twins: lists the drift commit" "$B"
expect "twins: --list-only reports drift without failing" 0 native/tool/twin_check.sh --list-only
twins "$A" "$B"
expect "twins: --verify-copy catches a stale copy" 1 native/tool/twin_check.sh --verify-copy
cp android/app/src/A.kt native/android/linux/A.kt
expect "twins: synced and copied passes" 0 native/tool/twin_check.sh --verify-copy
twins "$A" deadbee
expect "twins: an unknown sha is invalid" 1 native/tool/twin_check.sh
twins "$B" "$A"
expect "twins: last synced older than the copy is invalid" 1 native/tool/twin_check.sh
twins "$A" "$B"
expect "twins: --kind res skips Kotlin rows" 0 native/tool/twin_check.sh --kind res
# Two Flutter lines (E20-S06): a freeze snapshot S whose parent is the fork point, and a release line with fix F.
cp android/app/src/A.kt native/android/linux/A.kt; twins "$B" "$B"; commit "chore(tool): synced [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
Y="$(git rev-parse --short HEAD)"
git branch -q release
echo "class A-freeze" >android/app/src/A.kt; commit "chore(tool): snapshot freeze [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
S="$(git rev-parse --short HEAD)"
git checkout -q release
echo "class A-fix" >android/app/src/A.kt; commit "fix(tool): release fix [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
F="$(git rev-parse --short HEAD)"
echo "docs" >notes.md; commit "docs(tool): release notes [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
D="$(git rev-parse --short HEAD)"
git checkout -q work
twins "$S" "$S"
expect "twins: a row synced on the freeze line shows the release fix as drift, not as invalid" 1 native/tool/twin_check.sh --ref release
expect_out "twins: the release fix is listed" "$F"
expect_no_out "twins: the cross-line row is not invalid" "INVALID"
twins "$S" "$F"
expect "twins: a freeze-line copy synced to the release fix passes" 0 native/tool/twin_check.sh --ref release
git checkout -q --orphan lone && echo lone >android/app/src/A.kt && commit "chore(tool): orphan [skip ci]" "Body." "${GOOD_TRAILERS[@]}"
O="$(git rev-parse --short HEAD)"; git checkout -q -f work
twins "$S" "$O"
expect "twins: a last synced commit with no shared history is invalid" 1 native/tool/twin_check.sh --ref release
expect_out "twins: says unrelated" "older than \(or unrelated to\)"
expect "twins: the ref defaults to origin/master when it exists" 0 bash -c \
  "git update-ref refs/remotes/origin/master release && native/tool/twin_check.sh --list-only | grep -q 'against origin/master'"
git update-ref -d refs/remotes/origin/master
# The fix ledger: every Flutter commit since the freeze fork point has a row.
twins "$S" "$F"
expect "fixes: no start is a cannot-check (2)" 2 native/tool/twin_check.sh --fixes --ref release
printf '\n<!-- fix-ledger since=%s -->\n| Flutter commit | Subject | Native twin |\n|---|---|---|\n' "$Y" >>native/TWINS.md
expect "fixes: commits without a row fail" 1 native/tool/twin_check.sh --fixes --ref release
expect_out "fixes: lists the missing fix" "MISSING $F"
expect_out "fixes: lists the missing docs commit" "MISSING $D"
printf '| %s | fix(tool): release fix [skip ci] | native/android/linux/A.kt |\n' "$F" >>native/TWINS.md
expect "fixes: one row still missing fails" 1 native/tool/twin_check.sh --fixes --ref release
expect_no_out "fixes: the covered fix is not listed" "MISSING $F"
printf '| 0000000 | docs(tool): release notes [skip ci] | not applicable: docs only |\n' >>native/TWINS.md
expect "fixes: a rebased commit matches by subject; all covered passes" 0 native/tool/twin_check.sh --fixes --ref release
printf '| %s | fix(tool): release fix [skip ci] |  |\n' "$F" >>native/TWINS.md
expect "fixes: a row with no twin and no reason is invalid" 1 native/tool/twin_check.sh --fixes --ref release
: >"$R/empty.md"
expect "fixes: --since overrides the marker" 0 native/tool/twin_check.sh --fixes --ref release --since "$D" --twins "$R/empty.md"

# ------------------------------------------------------------------------------------------------- ladder plumbing
R="$(new_repo)"; cd "$R" || exit 1
# shellcheck source=../lib/common.sh
mods="$(source native/tool/lib/common.sh; printf '%s\n' native/core/common/src/x.kt native/ui/kit/src/a.kt android/app/Main.kt native/tool/t0.sh native/build-logic/x.kts | oc_paths_to_modules | paste -sd' ')"
expect "ladder: paths map to modules (Flutter android/ ignored)" 0 test "$mods" = ":core:common :ui:kit build-logic"
tasks="$(source native/tool/lib/common.sh; oc_module_test_tasks :ui:kit | paste -sd' ')"
expect "ladder: a golden module verifies Roborazzi" 0 test "$tasks" = "desktopTest compileAndroidMain verifyRoborazziAndroidHostTest"
tasks="$(source native/tool/lib/common.sh; oc_module_test_tasks :ui:kit record | paste -sd' ')"
expect "ladder: --record records Roborazzi" 0 test "$tasks" = "desktopTest compileAndroidMain recordRoborazziAndroidHostTest"
echo x >native/core/common/C.kt
expect "ladder: t1 dry run lists the touched module" 0 native/tool/t1.sh --base native/main --globs 'native/**' --dry-run
expect_out "ladder: t1 tasks include :core:common:desktopTest" 'tasks: .*:core:common:desktopTest'
expect "ladder: t1 fails the write set before any build" 1 native/tool/t1.sh --base native/main --globs 'native/tool/**' --dry-run
expect "ladder: t1 refuses to record goldens off the VPS" 2 env OC_VPS_HOST= native/tool/t1.sh --base native/main --record :ui:kit --dry-run --where local
expect "ladder: t0 rejects an unknown module (2)" 2 native/tool/t0.sh :no:such
expect "ladder: t3 without an APK cannot run (2)" 2 native/tool/t3.sh
expect "ladder: t3 refuses a phone serial (2)" 2 native/tool/t3.sh "$R/native/tool/t0.sh" --serial ABC123
expect "ladder: t4 without APKs cannot run (2)" 2 native/tool/t4.sh
expect "ladder: vps_gradle without OC_VPS_HOST cannot run (2)" 2 env OC_VPS_HOST= native/tool/vps_gradle.sh -- help
expect "ladder: vps_gradle dry run never prints the host" 0 env OC_VPS_HOST="$P10" native/tool/vps_gradle.sh --dry-run -- :core:common:desktopTest
expect_no_out "ladder: the host stays out of the dry-run output" "$P10"
expect_out "ladder: an APK task uses the separate -apk folder" 'ocn-'
expect "ladder: vps_gradle sends APK builds to a separate folder" 0 bash -c "OC_VPS_HOST=h native/tool/vps_gradle.sh --unit u --dry-run -- :androidApp:assembleStableRelease | grep -q 'ocn-u-apk'"
# vps_gradle.sh end to end through an ssh shim that runs the "remote" side on this machine with its own HOME.
if command -v rsync >/dev/null; then
  R="$(new_repo)"; cd "$R" || exit 1
  mkdir -p "$R/bin" "$R/vpshome"
  cat >"$R/bin/ssh" <<'SH'
#!/usr/bin/env bash
while [[ "${1:-}" == -o ]]; do shift 2; done
shift # host
export HOME="$FAKE_VPS_HOME"; cd "$HOME" || exit 255
if (($# == 1)); then exec bash -c "$1"; else exec "$@"; fi
SH
  cat >native/gradlew <<'SH'
#!/usr/bin/env bash
echo "fake gradle $*"
mkdir -p core/common/build/test-results/desktopTest
echo '<testsuite name="x" tests="3"></testsuite>' >core/common/build/test-results/desktopTest/TEST-x.xml
exit "${FAKE_GRADLE_RC:-0}"
SH
  chmod +x "$R/bin/ssh" native/gradlew; echo "uncommitted" >native/untracked.txt
  export FAKE_VPS_HOME="$R/vpshome"
  expect "vps: syncs, runs under the lock and pulls reports back" 0 env PATH="$R/bin:$PATH" OC_VPS_HOST=vps native/tool/vps_gradle.sh --unit u -- :core:common:desktopTest
  expect "vps: uncommitted files reach the VPS copy" 0 test -f "$R/vpshome/wt/ocn-u/native/untracked.txt"
  expect "vps: test results come back" 0 test -f native/core/common/build/test-results/desktopTest/TEST-x.xml
  expect "vps: a Gradle failure is exit 1" 1 env PATH="$R/bin:$PATH" OC_VPS_HOST=vps FAKE_GRADLE_RC=1 native/tool/vps_gradle.sh --unit u --no-sync -- help
  expect "vps: too little disk cannot run (2)" 2 env PATH="$R/bin:$PATH" OC_VPS_HOST=vps native/tool/vps_gradle.sh --unit u --no-sync --min-disk-gb 999999 -- help
  exec 9>"$R/vpshome/.oc-native-build.lock"; flock 9
  expect "vps: a held lock cannot run (2)" 2 env PATH="$R/bin:$PATH" OC_VPS_HOST=vps OC_LOCK_WAIT=1 native/tool/vps_gradle.sh --unit u --no-sync -- help
  exec 9>&-
  expect "vps: an APK build uses the -apk copy" 0 env PATH="$R/bin:$PATH" OC_VPS_HOST=vps native/tool/vps_gradle.sh --unit u -- :androidApp:assembleStableRelease
  expect "vps: the -apk copy exists" 0 test -d "$R/vpshome/wt/ocn-u-apk/native"
  unset FAKE_VPS_HOME
else
  echo "skip vps end-to-end tests: rsync is not installed"
fi
# Local Gradle runs through a fake gradlew: cwd must be native/, one -p at most, exit classes and MISSING tasks.
if command -v java >/dev/null; then
  R="$(new_repo)"; cd "$R" || exit 1
  cat >native/gradlew <<'SH'
#!/usr/bin/env bash
[[ "$PWD" == */native ]] || { echo "wrong cwd $PWD"; exit 3; }
n=0; for a in "$@"; do [[ "$a" == -p ]] && n=$((n + 1)); done
((n <= 1)) || { echo "Multiple arguments were provided for command-line option '-p'."; exit 1; }
case "${FAKE_GRADLE:-ok}" in
  ok) mkdir -p core/common/build/test-results/desktopTest
      echo '<testsuite name="x" tests="2"><testcase classname="C" name="B-X-001 ok"/></testsuite>' >core/common/build/test-results/desktopTest/TEST-x.xml
      exit 0 ;;
  red) mkdir -p core/common/build/test-results/desktopTest
       echo '<testsuite name="x" tests="1"><testcase classname="C" name="B-X-002 red"><failure/></testcase></testsuite>' >core/common/build/test-results/desktopTest/TEST-y.xml
       exit 1 ;;
  missing) echo "Task 'analyzeStableReleaseR8Config' not found in project ':androidApp'."; exit 1 ;;
  net) echo "Received status code 429 from server: Too Many Requests"; exit 1 ;;
esac
SH
  chmod +x native/gradlew
  H="$TMP_ROOT/home$RANDOM"; mkdir -p "$H"
  low=(env OC_MIN_FREE_MB=0 OC_T2_MIN_DISK_GB=0 OC_BUILD_LOCK_FILE="$H/build.lock" HOME="$H")
  expect "ladder: t0 passes on green tests" 0 "${low[@]}" native/tool/t0.sh :core:common B-X-001
  expect_out "ladder: t0 counts the tests" 'tests run: 2'
  expect "ladder: t0 fails on a red test" 1 "${low[@]}" FAKE_GRADLE=red native/tool/t0.sh :core:common
  expect_out "ladder: t0 names the failing test" 'C > B-X-002 red'
  expect "ladder: t0 maps a 429 to could-not-run (2)" 2 "${low[@]}" FAKE_GRADLE=net native/tool/t0.sh :core:common
  expect "ladder: t2 build-logic step runs from native/ with one -p" 0 "${low[@]}" native/tool/t2.sh --where local --steps build-logic
  expect_out "ladder: a --steps run is PARTIAL" 'PARTIAL run'
  expect "ladder: t2 reports a missing gate task as a failure" 1 "${low[@]}" FAKE_GRADLE=missing native/tool/t2.sh --where local --steps r8-config
  expect_out "ladder: t2 names the missing task" 'MISSING: .*analyzeStableReleaseR8Config'
  echo x >native/core/common/C.kt
  expect "ladder: t1 runs the touched module's tasks, lint and detekt locally (E02-S03)" 0 "${low[@]}" OC_DETEKT_CMD="$FAKE_DETEKT" native/tool/t1.sh --base native/main --globs 'native/**' --where local
  expect "ladder: Q-TESTROT t1 compiles every module's tests" 0 bash -c 'grep -q "^step test-compile: .*--continue compileAllTests$" native/build/native-t1/*/summary.txt'
  expect "ladder: E02-S03 t1 runs the switch release lint" 0 bash -c 'grep -q "^step lint: .*:androidApp:lintSwitchRelease$" native/build/native-t1/*/summary.txt'
  expect "ladder: E02-S03 t1 runs detekt on the touched module" 0 bash -c 'grep -qE "^step detekt: .*detekt.sh --base native/main :core:common$" native/build/native-t1/*/summary.txt'
  expect "ladder: E02-S13 t1 runs the layout baseline ratchet" 0 bash -c 'grep -qE "^step layout-baseline: .*layout_baseline.sh --base native/main$" native/build/native-t1/*/summary.txt'
  expect "ladder: t1 runs the align baseline ratchet" 0 bash -c 'grep -qE "^step align-baseline: .*layout_baseline.sh --kind align --base native/main$" native/build/native-t1/*/summary.txt'
  echo 'val x = 1 // DETEKT_BAD' >native/core/common/D.kt
  expect "ladder: E02-S03 t1 fails on a new detekt finding" 1 "${low[@]}" OC_DETEKT_CMD="$FAKE_DETEKT" native/tool/t1.sh --base native/main --where local
  rm native/core/common/D.kt
  printf 'versionName=3.0.0-dev\nversionCode=10003\n' >native/version.properties
  printf '# B\n\n## Ledger\n\n| versionCode | kind | date | for |\n|---|---|---|---|\n| 10003 | seen | 2026-11-03 | previews |\n' >native/BUILD_NUMBERS.md
  expect "ladder: E01-S09 t1 fails when version.properties is not above a known number" 1 "${low[@]}" OC_DETEKT_CMD="$FAKE_DETEKT" native/tool/t1.sh --base native/main --where local
  native/tool/version_code.sh allocate --kind build --for "dev line" >/dev/null
  expect "ladder: E01-S09 t1 passes once the number is allocated" 0 "${low[@]}" OC_DETEKT_CMD="$FAKE_DETEKT" native/tool/t1.sh --base native/main --where local
  rm native/version.properties native/BUILD_NUMBERS.md
  exec 8>"$H/build.lock"; flock 8
  expect "ladder: t1 with the build slot held cannot run (2)" 2 "${low[@]}" OC_LOCK_WAIT=1 OC_DETEKT_CMD="$FAKE_DETEKT" native/tool/t1.sh --base native/main --where local
  exec 8>&-
else
  echo "skip local ladder tests: no java"
fi
expect "ladder: t2 dry run lists every step" 0 native/tool/t2.sh --dry-run --where local
expect_out "ladder: t2 includes the assemble step" 'step assemble: ./gradlew :androidApp:assembleSwitchRelease :androidApp:assemblePreviewRelease'
expect_out "ladder: Q-TESTROT t2 compiles every module's tests" 'step test-compile: ./gradlew --continue compileAllTests'
expect_out "ladder: t2 lints the switch release" 'step lint: ./gradlew :androidApp:lintSwitchRelease'
expect_out "ladder: t2 analyzes the switch release R8 config" 'step r8-config: ./gradlew :androidApp:analyzeSwitchReleaseR8Config'
expect "ladder: t2 names no stable flavor and no undefined property (E02-S07)" 1 \
  grep -nE 'Stable|debugSignRelease' native/tool/ladder/t2.tasks
expect "ladder: t2 --resolve and --dry-run exclude each other" 2 native/tool/t2.sh --dry-run --resolve
expect "ladder: a run writes exit-code" 0 bash -c 'ls native/build/native-t2/*/exit-code >/dev/null'

# ------------------------------------------------------------------------------------------- qa/detekt.sh (E02-S03)
R="$(new_repo)"; cd "$R" || exit 1
dk=(env OC_DETEKT_CMD="$FAKE_DETEKT" OC_BUILD_LOCK_FILE="$TMP_ROOT/dk.lock")
expect "B-BUILD-023 detekt: before any baseline exists the ratchet is the adoption bootstrap" 0 "${dk[@]}" native/tool/qa/detekt.sh --base native/main
expect_out "B-BUILD-023 detekt: says bootstrap" 'ratchet: bootstrap'
echo 'val a = 1 // DETEKT_BAD' >native/core/common/A.kt; echo 'val b = 1 // DETEKT_BAD' >native/core/common/B.kt
expect "E02-S03 detekt: --create-baseline writes the module baseline" 0 "${dk[@]}" native/tool/qa/detekt.sh :core:common --create-baseline
expect "E02-S03 detekt: the baseline file is per module" 0 test -f native/config/detekt/baseline/core-common.xml
expect "E02-S03 detekt: a clean module keeps no baseline" 0 "${dk[@]}" native/tool/qa/detekt.sh ui/kit --create-baseline
expect "E02-S03 detekt: no file for the clean module" 1 test -e native/config/detekt/baseline/ui-kit.xml
git add -A && git commit -q -m "chore(tool): adopt detekt [skip ci]" -m "Base." && git branch -f native/main HEAD
expect "E02-S03 detekt: baselined findings pass" 0 "${dk[@]}" native/tool/qa/detekt.sh :core:common --base native/main
echo 'val c = 1 // DETEKT_BAD' >native/core/common/C.kt
expect "E02-S03 detekt: a new finding fails" 1 "${dk[@]}" native/tool/qa/detekt.sh :core:common --base native/main
expect_out "E02-S03 detekt: names the new finding" 'NEW FINDINGS'
cp native/config/detekt/baseline/core-common.xml "$TMP_ROOT/kept.xml"
expect "E02-S03 detekt: re-baselining it is possible" 0 "${dk[@]}" native/tool/qa/detekt.sh :core:common --create-baseline
expect "B-BUILD-023 detekt: but a baseline that grew fails the ratchet" 1 "${dk[@]}" native/tool/qa/detekt.sh --base native/main
expect_out "B-BUILD-023 detekt: names the added entry" '\+ Fake:C.kt'
rm native/core/common/C.kt native/core/common/B.kt; cp "$TMP_ROOT/kept.xml" native/config/detekt/baseline/core-common.xml
sed -i '/Fake:B.kt/d' native/config/detekt/baseline/core-common.xml
expect "B-BUILD-023 detekt: a baseline that shrank passes" 0 "${dk[@]}" native/tool/qa/detekt.sh :core:common --base native/main
expect_out "B-BUILD-023 detekt: reports the shrink" 'shrank 2 -> 1'
printf '<SmellBaseline><CurrentIssues><ID>Fake:K.kt</ID></CurrentIssues></SmellBaseline>\n' >native/config/detekt/baseline/ui-kit.xml
expect "B-BUILD-023 detekt: a new baseline for a module that had none fails" 1 "${dk[@]}" native/tool/qa/detekt.sh --base native/main
expect_out "B-BUILD-023 detekt: names the new baseline" 'NEW baseline .*ui-kit.xml'
rm native/config/detekt/baseline/ui-kit.xml
echo 'DETEKT_CONFIG_ERROR' >native/core/common/E.kt
expect "E02-S03 detekt: a detekt error is could-not-run (2)" 2 "${dk[@]}" native/tool/qa/detekt.sh :core:common --base native/main
rm native/core/common/E.kt
expect "E02-S03 detekt: an unknown base cannot check (2)" 2 "${dk[@]}" native/tool/qa/detekt.sh --base no/such/ref
expect "E02-S03 detekt: --all finds every module" 0 "${dk[@]}" native/tool/qa/detekt.sh --all --base native/main
expect_out "E02-S03 detekt: --all includes ui/kit" 'detekt :ui:kit: ok'
expect "E02-S03 detekt: a bad cached jar is refused (2)" 2 env OC_DETEKT_CACHE_DIR="$TMP_ROOT/jarcache" bash -c \
  'mkdir -p "$OC_DETEKT_CACHE_DIR" && echo tampered >"$OC_DETEKT_CACHE_DIR/detekt-cli-1.23.8-all.jar" && native/tool/qa/detekt.sh :core:common --base native/main'
expect_out "E02-S03 detekt: says checksum" 'checksum mismatch'

# ------------------------------------------------------------------ qa/detekt.sh --new-against: the true ratchet
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p native/core/common/pkg
echo 'val a = 1 // DETEKT_FIND OldMagic' >native/core/common/Old.kt
echo 'val b = 1 // DETEKT_FIND OldLong' >native/ui/kit/OldKit.kt
git add -A && git commit -q -m "chore(tool): old findings [skip ci]" -m "Base." && git branch -f native/main HEAD
na=(env OC_DETEKT_CMD="$FAKE_DETEKT" OC_BUILD_LOCK_FILE="$TMP_ROOT/na.lock" OC_DETEKT_EXCEPTIONS=/dev/null)
expect "B-BUILD-024 detekt ratchet: old findings are not new" 0 "${na[@]}" native/tool/qa/detekt.sh :core:common :ui:kit --new-against native/main
expect_out "B-BUILD-024 detekt ratchet: prints the total, new and old counts" 'detekt :core:common: ok \(total 1, new 0, old 1'
echo 'val c = 1 // DETEKT_FIND FreshOne' >native/ui/kit/Fresh.kt
expect "B-BUILD-024 detekt ratchet: a new finding in another module fails" 1 "${na[@]}" native/tool/qa/detekt.sh :core:common :ui:kit --new-against native/main
expect_out "B-BUILD-024 detekt ratchet: names the module with its counts" 'detekt :ui:kit: NEW FINDINGS \(new 1, total 2, old 1'
expect_out "B-BUILD-024 detekt ratchet: the untouched module stays ok" 'detekt :core:common: ok'
rm native/ui/kit/Fresh.kt
echo 'val a2 = 2 // DETEKT_FIND OldMagic' >native/core/common/Twin.kt
expect "B-BUILD-024 detekt ratchet: one more of an old kind of finding is new" 1 "${na[@]}" native/tool/qa/detekt.sh :core:common --new-against native/main
rm native/core/common/Twin.kt
git mv native/core/common/Old.kt native/core/common/pkg/Renamed.kt
expect "B-BUILD-024 detekt ratchet: an old finding in a moved and renamed file is still old" 0 "${na[@]}" native/tool/qa/detekt.sh :core:common --new-against native/main
expect_out "B-BUILD-024 detekt ratchet: the moved finding counts as old" 'total 1, new 0, old 1'
expect "B-BUILD-024 detekt ratchet: an unknown ref cannot check (2)" 2 "${na[@]}" native/tool/qa/detekt.sh :core:common --new-against no/such/ref
expect "B-BUILD-024 detekt ratchet: --all runs every module" 0 "${na[@]}" native/tool/qa/detekt.sh --all --new-against native/main
expect_out "B-BUILD-024 detekt ratchet: --all counts the kit's old finding" 'detekt :ui:kit: ok \(total 1'
echo 'val d = 1 // DETEKT_FIND Brand' >native/ui/kit/Brand.kt
expect "B-BUILD-024 detekt lane script: exits 0 and leaves the report" 0 "${na[@]}" native/tool/ci/detekt_lane.sh native/main --all
expect "B-BUILD-024 detekt lane script: the report names the new finding per module" 0 \
  python3 -c "import json,sys; r=json.load(open('native/reports/detekt.json')); sys.exit(0 if r['findings']=={':ui:kit':1} and r['totals'][':core:common']==1 else 1)"

# ------------------------------------------------------------------ ci_verdict.sh / verdict_log.sh (CI egress, B-CI-307)
# A stand-in for gh: FAKE_DOWNLOAD=refuse answers the artifact download as GitHub does when the account is over its egress
# limit; FAKE_LOG=refuse does the same for the logs; FAKE_CUSTOM is the custom.json the run "produced".
FAKE_GH="$TMP_ROOT/fake-gh.sh"
cat >"$FAKE_GH" <<'SH'
#!/usr/bin/env bash
args="$*"
custom=${FAKE_CUSTOM:-'{"failed":false,"gradle_ran":true}'}
case "$args" in
  *"--json status"*) echo '{"status":"completed"}' ;;
  *"--json jobs"*) echo '{"jobs":[{"name":"custom tasks","conclusion":"success"}],"displayTitle":"Native CI"}' ;;
  *"run download"*)
    if [ "${FAKE_DOWNLOAD:-ok}" = refuse ]; then echo "HTTP 503: Egress is over the account limit" >&2; exit 1; fi
    while (($#)); do [ "$1" = -D ] && dir="$2"; shift; done
    mkdir -p "$dir/report-custom"; printf '%s' "$custom" >"$dir/report-custom/custom.json" ;;
  *"--log"*)
    if [ "${FAKE_LOG:-ok}" = refuse ]; then echo "HTTP 503: Egress is over the account limit" >&2; exit 1; fi
    printf 'custom tasks\tCustom report\t2026-11-17T00:00:00.0000000Z OC-VERDICT custom.json %s\n' "$custom" ;;
  *) echo "fake gh: unexpected $args" >&2; exit 9 ;;
esac
SH
chmod +x "$FAKE_GH"
R="$(new_repo)"; cd "$R" || exit 1
cv=(env GH="$FAKE_GH" TREE="$R" OC_VERDICT_DIR="$TMP_ROOT/verdicts" bash native/tool/ci/ci_verdict.sh 123)
cp "$TOOL_SRC/ci/summary.py" native/tool/ci/summary.py 2>/dev/null
expect "B-CI-307 verdict: artifacts that download are read as before (PASS)" 0 "${cv[@]}"
expect_no_out "B-CI-307 verdict: no 'from logs' when the artifacts came" 'read from logs'
expect "B-CI-307 verdict: a refused download falls back to the logs and still gives the verdict" 0 env FAKE_DOWNLOAD=refuse "${cv[@]}"
expect_out "B-CI-307 verdict: and says plainly that it read the logs" 'verdict read from logs'
expect "B-CI-307 verdict: a FAIL in the logs is a FAIL, not hidden by the fallback" 1 env FAKE_DOWNLOAD=refuse FAKE_CUSTOM='{"failed":true,"gradle_ran":true}' "${cv[@]}"
expect "B-CI-307 verdict: no artifacts and no logs is its own exit code (4), never pass or fail" 4 env FAKE_DOWNLOAD=refuse FAKE_LOG=refuse "${cv[@]}"
expect_out "B-CI-307 verdict: with the exact words" 'verdict unreadable: download refused \(egress limit\)'
mkdir -p "$TMP_ROOT/vl" && echo '{"b": 2,  "a": [1]}' >"$TMP_ROOT/vl/custom.json"
expect "B-CI-307 verdict log: prints each report file as one marked line" 0 bash native/tool/ci/verdict_log.sh "$TMP_ROOT/vl"
expect_out "B-CI-307 verdict log: the line carries the file name and compact JSON" 'OC-VERDICT custom.json \{"b":2,"a":\[1\]\}'

# ------------------------------------------------------------------ base_check.sh (CI egress, B-CI-308): a too-old base
R="$(new_repo)"; cd "$R" || exit 1
git branch old
for i in $(seq 1 31); do mkdir -p native/core/m$i; printf 'plugins { id("oc.kmp.library") }\n' >native/core/m$i/build.gradle.kts; done
git add -A && git commit -q -m "chore(tool): the line moves on [skip ci]" -m "Base." && git branch -f line HEAD
echo 'val x = 1' >native/core/common/X.kt; git add -A && git commit -q -m "chore(tool): the branch changes one module [skip ci]" -m "Base."
expect "B-CI-308 base check: a work branch whose base makes the lane run ALL is refused" 1 native/tool/ci/base_check.sh old line native/my-branch
expect_out "B-CI-308 base check: the refusal says what happened" 'base=old makes the fast lane run ALL modules'
expect_out "B-CI-308 base check: and carries the exact command to rerun" 'gh workflow run native-ci.yml --ref native/my-branch -f lane=fast -f runner=github -f base=[0-9a-f]{12}'
expect "B-CI-308 base check: the line itself is only warned" 0 native/tool/ci/base_check.sh old line native/glass-next
expect_out "B-CI-308 base check: the warning is plain" 'warning: base=old'
expect "B-CI-308 base check: the branch's merge-base is accepted" 0 native/tool/ci/base_check.sh "$(git merge-base HEAD line)" line native/my-branch
expect "B-CI-308 base check: so is a base with a small diff" 0 native/tool/ci/base_check.sh HEAD~1 line native/my-branch

# ------------------------------------------------------------------ fast_tasks.sh (B-CI-313): a change selects every dependent, transitively
# Plugins add dependencies that no module's build file names (oc.kmp.feature adds :ui:words, :ui:kit, ...; oc.kmp.library adds
# :core:testing), and a dependent of a dependent is a dependent: a words change must reach every feature and the app.
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p native/ui/words native/ui/shell native/feature/alpha native/feature/beta native/engine/solo native/androidApp native/android/notify/src/test
printf 'plugins { id("oc.kmp.library") }\n' >native/ui/words/build.gradle.kts
printf 'plugins { id("oc.kmp.compose") }\nkotlin { sourceSets.commonMain.dependencies { implementation(\n    project(":ui:words")\n) } }\n' >native/ui/kit/build.gradle.kts
printf 'plugins { id("oc.kmp.compose") }\nkotlin { sourceSets.commonMain.dependencies { implementation(project(":ui:kit")) } }\n' >native/ui/shell/build.gradle.kts
printf 'plugins { id("oc.kmp.feature") }\n' >native/feature/alpha/build.gradle.kts
printf 'plugins { id("oc.kmp.feature") }\n' >native/feature/beta/build.gradle.kts
printf 'plugins { id("oc.kmp.library") }\n' >native/engine/solo/build.gradle.kts
printf 'plugins { id("oc.android.library") }\n' >native/android/notify/build.gradle.kts
printf 'plugins { id("oc.android.application") }\ndependencies { implementation(project(":ui:shell"))\n implementation(\n  project(":feature:alpha")) }\n' >native/androidApp/build.gradle.kts
git add -A && git commit -q -m "chore(tool): a small module graph [skip ci]" -m "Base." && git branch -f line HEAD
echo 'x' >native/ui/words/Words.kt; git add -A && git commit -q -m "chore(tool): a words change [skip ci]" -m "Base."
expect "B-CI-313 fast selection: a words change picks the module itself" 0 native/tool/ci/fast_tasks.sh line
expect_out "B-CI-313 fast selection: :ui:words" '^:ui:words:desktopTest$'
expect_out "B-CI-313 fast selection: its direct dependent :ui:kit" '^:ui:kit:desktopTest$'
expect_out "B-CI-313 fast selection: the dependent of a dependent, :ui:shell" '^:ui:shell:desktopTest$'
expect_out "B-CI-313 fast selection: every feature, though no feature build file names :ui:words (alpha)" '^:feature:alpha:desktopTest$'
expect_out "B-CI-313 fast selection: every feature (beta)" '^:feature:beta:desktopTest$'
expect_no_out "B-CI-313 fast selection: a module that does not depend on words is left out" ':engine:solo:desktopTest'
git checkout -q line; git checkout -q -b leaf; echo 'x' >native/core/common/Leaf.kt; git add -A && git commit -q -m "chore(tool): a core change [skip ci]" -m "Base."
expect "B-CI-313 fast selection: a change in :core:common reaches a module that only gets it from its plugin" 0 native/tool/ci/fast_tasks.sh line
expect_out "B-CI-313 fast selection: (a feature)" '^:feature:alpha:desktopTest$'

# B-CI-313b: hub narrowing on job branches (avoiding the 30-module ALL cliff) while keeping conservative ALL on
# line / merge-proof / master branches.
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p native/ui/words/src/commonMain/composeResources/values native/tools/strings/src/test/kotlin native/ui/kit/src/commonMain/kotlin native/ui/kit/src/desktopTest/kotlin native/engine/solo/src/commonMain/kotlin
printf 'plugins { id("oc.kmp.library") }\n' >native/ui/words/build.gradle.kts
printf 'plugins { id("oc.jvm.library") }\n' >native/tools/strings/build.gradle.kts
printf 'plugins { id("oc.kmp.library") }\n' >native/engine/solo/build.gradle.kts
printf 'package oc.kit\nfun KitSpecialChip() = Unit\n' >native/ui/kit/src/commonMain/kotlin/KitSpecialChip.kt
printf 'package oc.kit\nclass KitChipTest\n' >native/ui/kit/src/desktopTest/kotlin/KitChipTest.kt
printf '<resources><string name="only_in_f1">Hello</string><string name="shared_all">All</string></resources>\n' >native/ui/words/src/commonMain/composeResources/values/strings_f1.xml
printf 'class DriftTest\n' >native/tools/strings/src/test/kotlin/DriftTest.kt
for i in $(seq 1 34); do
  mkdir -p "native/feature/f$i/src/commonMain/kotlin"
  printf 'plugins { id("oc.kmp.feature") }\n' >"native/feature/f$i/build.gradle.kts"
  printf 'package oc.f%d\nfun screen%d() = Unit\n' "$i" "$i" >"native/feature/f$i/src/commonMain/kotlin/Screen$i.kt"
done
printf 'package oc.f1\nfun screen1() { KitSpecialChip(); val s = Res.string.only_in_f1 }\n' >native/feature/f1/src/commonMain/kotlin/Screen1.kt
printf 'package oc.f2\nfun screen2() { KitSpecialChip() }\n' >native/feature/f2/src/commonMain/kotlin/Screen2.kt
git add -A && git commit -q -m "chore(tool): 34-feature hub graph [skip ci]" -m "Base." && git branch -f line HEAD

# 1) Job branch editing one ui:kit component selects only :ui:kit and its actual consumers (f1, f2), never ALL.
git checkout -q -b native/glm-kit-chip line
printf 'package oc.kit\nfun KitSpecialChip() = 1\n' >native/ui/kit/src/commonMain/kotlin/KitSpecialChip.kt
git add -A && git commit -q -m "fix(ui-kit): chip tweak [skip ci]" -m "Tweak chip."
expect "B-CI-313 smart selection: job branch ui:kit change avoids ALL cliff" 0 native/tool/ci/fast_tasks.sh line 30 native/glm-kit-chip
expect_out "B-CI-313 smart selection: selects :ui:kit" '^:ui:kit:desktopTest$'
expect_out "B-CI-313 smart selection: selects consumer :feature:f1" '^:feature:f1:desktopTest$'
expect_out "B-CI-313 smart selection: selects consumer :feature:f2" '^:feature:f2:desktopTest$'
expect_no_out "B-CI-313 smart selection: does not fall back to ALL" 'ALL'
expect_no_out "B-CI-313 smart selection: skips unrelated :feature:f10" ':feature:f10:desktopTest'
expect_no_out "B-CI-313 smart selection: skips unrelated :engine:solo" ':engine:solo:desktopTest'
for protected in native/glass-next native/merge-proof-35 native/rf-merge-proof-1 master; do
  expect "B-CI-313 conservative: $protected still selects ALL on >30 hub fanout" 0 native/tool/ci/fast_tasks.sh line 30 "$protected"
  expect_out "B-CI-313 conservative: $protected output is ALL" '^ALL$'
done

# 2) Job branch editing a ui:kit test-only file selects only :ui:kit (zero dependents).
git checkout -q -b native/glm-kit-test-only line
printf 'package oc.kit\nclass KitChipTest { val x = 1 }\n' >native/ui/kit/src/desktopTest/kotlin/KitChipTest.kt
git add -A && git commit -q -m "test(ui-kit): chip test [skip ci]" -m "Test only."
expect "B-CI-313 smart selection: test-only ui:kit edit selects only :ui:kit" 0 native/tool/ci/fast_tasks.sh line 30 native/glm-kit-test-only
expect_out "B-CI-313 smart selection: test-only includes :ui:kit" '^:ui:kit:desktopTest$'
expect_no_out "B-CI-313 smart selection: test-only skips :feature:f1" ':feature:f1:desktopTest'
expect_no_out "B-CI-313 smart selection: test-only never returns ALL" 'ALL'

# 3) Job branch editing one string key in :ui:words + :tools:strings selects only :ui:words, :tools:strings, and :feature:f1.
git checkout -q -b native/glm-words-f1 line
printf '<resources><string name="only_in_f1">Hello world</string><string name="shared_all">All</string></resources>\n' >native/ui/words/src/commonMain/composeResources/values/strings_f1.xml
printf 'class DriftTest { val v = 2 }\n' >native/tools/strings/src/test/kotlin/DriftTest.kt
git add -A && git commit -q -m "fix(ui-words): update f1 copy [skip ci]" -m "Copy tweak."
expect "B-CI-313 smart selection: job branch ui:words XML change avoids ALL cliff" 0 native/tool/ci/fast_tasks.sh line 30 native/glm-words-f1
expect_out "B-CI-313 smart selection: words selects :ui:words" '^:ui:words:desktopTest$'
expect_out "B-CI-313 smart selection: words selects :tools:strings" '^:tools:strings:test$'
expect_out "B-CI-313 smart selection: words selects consumer :feature:f1" '^:feature:f1:desktopTest$'
expect_no_out "B-CI-313 smart selection: words does not fall back to ALL" 'ALL'
expect_no_out "B-CI-313 smart selection: words skips non-consumer :feature:f2" ':feature:f2:desktopTest'
expect "B-CI-313 conservative: merge-proof still selects ALL on ui:words change" 0 native/tool/ci/fast_tasks.sh line 30 native/merge-proof-99
expect_out "B-CI-313 conservative: merge-proof words output is ALL" '^ALL$'

# ------------------------------------------------------------------------------------ qa/layout_baseline.sh (E02-S13)
R="$(new_repo)"; cd "$R" || exit 1
expect "E02-S13 layout ratchet: before any baseline exists it is the adoption bootstrap" 0 native/tool/qa/layout_baseline.sh --base native/main
expect_out "E02-S13 layout ratchet: says bootstrap" 'layout ratchet: bootstrap'
mkdir -p native/config/layout/baseline
printf '# header\nshot_a\tphone\tedge-text\tFlush\nshot_a\ttablet\twide-text\tLong\n' >native/config/layout/baseline/feature-x.tsv
git add -A && git commit -q -m "chore(tool): adopt the layout guard [skip ci]" -m "Base." && git branch -f native/main HEAD
expect "E02-S13 layout ratchet: an unchanged baseline passes" 0 native/tool/qa/layout_baseline.sh --base native/main
printf 'shot_b\tphone\ttight\tSearch\n' >>native/config/layout/baseline/feature-x.tsv
expect "E02-S13 layout ratchet: a baseline that grew fails" 1 native/tool/qa/layout_baseline.sh --base native/main
expect_out "E02-S13 layout ratchet: names the added line" '\+ shot_b'
printf '# header\nshot_a\tphone\tedge-text\tFlush\n' >native/config/layout/baseline/feature-x.tsv
expect "E02-S13 layout ratchet: a baseline that shrank passes" 0 native/tool/qa/layout_baseline.sh --base native/main
expect_out "E02-S13 layout ratchet: reports the shrink" 'shrank 2 -> 1'
printf 'shot_c\tphone\tclipped\tChip\n' >native/config/layout/baseline/ui-kit.tsv
expect "E02-S13 layout ratchet: a new baseline for a module that had none fails" 1 native/tool/qa/layout_baseline.sh --base native/main
expect_out "E02-S13 layout ratchet: names the new baseline" 'NEW baseline .*ui-kit.tsv'
rm native/config/layout/baseline/ui-kit.tsv
expect "E02-S13 layout ratchet: an unknown base cannot check (2)" 2 native/tool/qa/layout_baseline.sh --base no/such/ref

# ------------------------------------------------------- the alignment gate: its ratchet and the device script
R="$(new_repo)"; cd "$R" || exit 1
expect "align ratchet: before any baseline exists it is the adoption bootstrap" 0 native/tool/qa/layout_baseline.sh --kind align --base native/main
expect_out "align ratchet: says bootstrap" 'align ratchet: bootstrap'
mkdir -p native/config/align/baseline
printf '# header\nshot_a\tstart-edge\t"Double margin"\n' >native/config/align/baseline/feature-x.tsv
git add -A && git commit -q -m "chore(tool): adopt the alignment gate [skip ci]" -m "Base." && git branch -f native/main HEAD
expect "align ratchet: an unchanged baseline passes" 0 native/tool/qa/layout_baseline.sh --kind align --base native/main
printf 'shot_b\tgap-step\t"Nine under"\n' >>native/config/align/baseline/feature-x.tsv
expect "align ratchet: a baseline that grew fails" 1 native/tool/qa/layout_baseline.sh --kind align --base native/main
expect_out "align ratchet: names the added line" '\+ shot_b'
expect "align ratchet: an unknown kind is a usage error" 2 native/tool/qa/layout_baseline.sh --kind nope --base native/main
mkdir -p native/config/align && cp "$TOOL_SRC/../config/align/spec.json" native/config/align/spec.json
expect "align_device.py: each device rule fires on its fixture" 0 python3 -I native/tool/design/align_device.py --self-test

# --------------------------------------------------------------------------------------- version_code.sh (E01-S09)
R="$(new_repo)"; cd "$R" || exit 1
ledger_rows() { grep -cE '^\| [0-9]+ \|' native/BUILD_NUMBERS.md; }
printf 'versionName=3.0.0-dev\nversionCode=10003\n' >native/version.properties
cat >native/BUILD_NUMBERS.md <<'EOF'
# Build numbers

## Ledger

| versionCode | kind | date | for |
|---|---|---|---|
| 10003 | seen | 2026-11-03 | native preview on an emulator |
| 900058 | seen | 2026-10-15 | Flutter VPS build on an emulator |
EOF
vc=(env OC_TODAY=2026-11-06)
expect "B-MIGR-004 versions: a tree below a number a device holds fails the check" 1 "${vc[@]}" native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: names the higher number" 'not above 900058'
expect "B-MIGR-004 versions: next build is above every known number" 0 native/tool/version_code.sh next
expect_out "B-MIGR-004 versions: 900059" '^900059$'
expect "B-MIGR-004 versions: next writes nothing" 0 grep -q '^versionCode=10003$' native/version.properties
expect "B-MIGR-004 versions: a release is the next multiple of 10" 0 native/tool/version_code.sh next --kind release
expect_out "B-MIGR-004 versions: 900060" '^900060$'
expect "B-MIGR-004 versions: allocate takes the number" 0 "${vc[@]}" native/tool/version_code.sh allocate --kind build --for "dev line"
expect "B-MIGR-004 versions: allocate writes version.properties" 0 grep -q '^versionCode=900059$' native/version.properties
expect "B-MIGR-004 versions: allocate keeps versionName" 0 grep -q '^versionName=3.0.0-dev$' native/version.properties
expect "B-MIGR-004 versions: allocate keeps the final newline" 0 bash -c '[[ "$(tail -c 1 native/version.properties | od -An -c | tr -d " ")" == "\\n" ]]'
expect "B-MIGR-004 versions: allocate adds the ledger row" 0 grep -q '^| 900059 | build | 2026-11-06 | dev line |$' native/BUILD_NUMBERS.md
expect "B-MIGR-004 versions: the allocated tree passes the check" 0 native/tool/version_code.sh check
expect "B-MIGR-004 versions: a release after a build" 0 "${vc[@]}" native/tool/version_code.sh allocate --kind release --for "owner candidate 1"
expect_out "B-MIGR-004 versions: 900060 after 900059" '^900060$'
expect "B-MIGR-004 versions: a release after a release is +10" 0 "${vc[@]}" native/tool/version_code.sh allocate --kind release --for "owner candidate 2"
expect_out "B-MIGR-004 versions: 900070" '^900070$'
rows="$(ledger_rows)"
expect "B-MIGR-004 versions: asking for a used number is refused" 1 "${vc[@]}" native/tool/version_code.sh allocate --kind build --for x --code 900070
expect_out "B-MIGR-004 versions: says never twice" 'never handed out twice'
expect "B-MIGR-004 versions: asking for a lower number is refused" 1 "${vc[@]}" native/tool/version_code.sh allocate --kind build --for x --code 900065
expect_out "B-MIGR-004 versions: says downgrade" 'downgrade'
expect "B-MIGR-004 versions: a refused allocation writes nothing" 0 test "$(ledger_rows)" = "$rows"
expect "B-MIGR-004 versions: and leaves version.properties" 0 grep -q '^versionCode=900070$' native/version.properties
expect "B-MIGR-004 versions: a seen number already in the ledger is refused" 1 native/tool/version_code.sh seen --code 900058 --for again
mkdir -p "$R/bin"; printf '#!/usr/bin/env bash\n[[ "$*" == *opencode_mobile.native ]] && echo "    versionCode=900200 minSdk=26" || echo "    versionCode=62 minSdk=26"\n' >"$R/bin/adb"
chmod +x "$R/bin/adb"
expect "B-MIGR-004 versions: a device holding a higher number raises the next one" 0 "${vc[@]}" OC_ADB="$R/bin/adb" native/tool/version_code.sh allocate --kind build --for "proof build" --device emulator-5584
expect_out "B-MIGR-004 versions: 900201" '^900201$'
expect "B-MIGR-004 versions: the device's number is recorded as seen" 0 grep -qE '^\| 900200 \| seen \|' native/BUILD_NUMBERS.md
expect "B-MIGR-004 versions: a device adb cannot read is could-not-run (2)" 2 env OC_ADB=false native/tool/version_code.sh next --device emulator-5584
echo '| 900201 | build | 2026-11-06 | merged twice |' >>native/BUILD_NUMBERS.md
expect "B-MIGR-004 versions: a number used twice fails the check" 1 native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: says used twice" '900201: used twice'
expect "B-MIGR-004 versions: and allocation refuses until it is fixed" 1 "${vc[@]}" native/tool/version_code.sh allocate --kind build --for x
expect "B-MIGR-004 versions: no arguments is a usage error (2)" 2 native/tool/version_code.sh
R="$(new_repo)"; cd "$R" || exit 1
printf 'versionName=3.0.0-dev\nversionCode=10003\n' >native/version.properties
printf '# Build numbers\n\n## Ledger\n\n| versionCode | kind | date | for |\n|---|---|---|---|\n| 4610 | seen | 2026-11-06 | owner phone |\n| 10003 | seen | 2026-11-03 | previews |\n| 900058 | retired | 2026-10-15 | wiped AVD |\n' >native/BUILD_NUMBERS.md
expect "B-MIGR-004 versions: a retired number does not raise the next build" 0 native/tool/version_code.sh next
expect_out "B-MIGR-004 versions: 10004" '^10004$'
expect "B-MIGR-004 versions: the first release after the dev line is 10010" 0 native/tool/version_code.sh next --kind release
expect_out "B-MIGR-004 versions: 10010" '^10010$'
expect "B-MIGR-004 versions: a retired number is never handed out again" 1 env OC_TODAY=2026-11-06 native/tool/version_code.sh allocate --kind build --for x --code 900058
expect "B-MIGR-004 versions: a device still holding a retired number shows up" 0 native/tool/version_code.sh next --installed 900058
expect_out "B-MIGR-004 versions: 900059" '^900059$'
printf '| 900057 | seen | 2026-11-06 | a lab device |\n' >>native/BUILD_NUMBERS.md
sed -i '/900058 | retired/d' native/BUILD_NUMBERS.md; printf '| 900058 | retired | 2026-10-15 | wiped AVD |\n' >>native/BUILD_NUMBERS.md
expect "B-MIGR-004 versions: the counter skips a retired number" 0 native/tool/version_code.sh next
expect_out "B-MIGR-004 versions: 900059 not 900058" '^900059$'

# Dynamic release-floor checks (disposable OC_NATIVE fixtures): current below highest release fails,
# release equality and higher builds pass, and seen/retired rules remain enforced.
F1="$TMP_ROOT/vc-floor-1"; mkdir -p "$F1"
cat >"$F1/BUILD_NUMBERS.md" <<'EOF'
# Build numbers

## Ledger

| versionCode | kind | date | for |
|---|---|---|---|
| 4610 | seen | 2026-11-06 | owner phone |
| 900058 | retired | 2026-10-15 | wiped AVD |
| 10186 | build | 2026-12-08 | 3.0.7 release candidate |
| 10210 | release | 2026-12-10 | native release 3.0.8+10210 (public lineage) |
EOF
printf 'versionName=3.0.7\nversionCode=10186\n' >"$F1/version.properties"
expect "B-MIGR-004 versions: allocated build below latest release fails check" \
  1 env OC_NATIVE="$F1" native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: names the higher release 10210" 'below release 10210'
printf 'versionName=3.0.8\nversionCode=10210\n' >"$F1/version.properties"
expect "B-MIGR-004 versions: current equal to latest release passes check" \
  0 env OC_NATIVE="$F1" native/tool/version_code.sh check
printf '| 10211 | build | 2026-12-14 | 3.0.9 isolated upgrade proof |\n' >>"$F1/BUILD_NUMBERS.md"
printf 'versionName=3.0.9\nversionCode=10211\n' >"$F1/version.properties"
expect "B-MIGR-004 versions: allocated build above latest release passes check" \
  0 env OC_NATIVE="$F1" native/tool/version_code.sh check
printf '| 10212 | seen | 2026-12-14 | newer device build |\n' >>"$F1/BUILD_NUMBERS.md"
expect "B-MIGR-004 versions: seen above current still fails after release floor" \
  1 env OC_NATIVE="$F1" native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: seen failure still names 10212" 'not above 10212'

F2="$TMP_ROOT/vc-floor-2"; mkdir -p "$F2"
cat >"$F2/BUILD_NUMBERS.md" <<'EOF'
# Build numbers

## Ledger

| versionCode | kind | date | for |
|---|---|---|---|
| 900058 | retired | 2026-10-15 | wiped AVD |
| 10210 | release | 2026-12-10 | native release 3.0.8+10210 (public lineage) |
| 10240 | build | 2026-12-15 | 3.0.9 test build |
| 10250 | release | 2026-12-16 | native release 3.0.9+10250 (public lineage) |
EOF
printf 'versionName=3.0.9\nversionCode=10240\n' >"$F2/version.properties"
expect "B-MIGR-004 versions: dynamic floor rejects build below future release" \
  1 env OC_NATIVE="$F2" native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: names future release 10250" 'below release 10250'
printf 'versionName=3.0.8\nversionCode=10210\n' >"$F2/version.properties"
expect "B-MIGR-004 versions: older release below newer release fails check" \
  1 env OC_NATIVE="$F2" native/tool/version_code.sh check
expect_out "B-MIGR-004 versions: older release names 10250" 'below release 10250'
printf 'versionName=3.0.9\nversionCode=10250\n' >"$F2/version.properties"
expect "B-MIGR-004 versions: future release equality passes check" \
  0 env OC_NATIVE="$F2" native/tool/version_code.sh check
printf '| 10251 | build | 2026-12-16 | 3.0.10 test build |\n' >>"$F2/BUILD_NUMBERS.md"
printf 'versionName=3.0.10\nversionCode=10251\n' >"$F2/version.properties"
expect "B-MIGR-004 versions: build above future release passes check" \
  0 env OC_NATIVE="$F2" native/tool/version_code.sh check

# ---------------------------------------------------------------- qa/compile_desktop_tests.sh (scoreboard item 0.3)
R="$(new_repo)"; cd "$R" || exit 1
mkdir -p native/core/common/src/commonTest native/ui/kit/src/desktopTest native/ui/words
printf 'plugins { id("oc.kmp.library") }\n' >native/ui/words/build.gradle.kts   # no test sources: not compiled
cat >"$R/stub_gradle" <<'STUB'
#!/usr/bin/env bash
# Plays Gradle: STUB_BREAK names a module whose test compile fails, STUB_SKIP one whose task never runs.
rc=0
for a in "$@"; do
  case "$a" in
    :*:compileTestKotlinDesktop)
      m="${a%:compileTestKotlinDesktop}"
      [[ "$m" == "${STUB_SKIP:-}" ]] && continue
      echo "> Task $a"
      if [[ "$m" == "${STUB_BREAK:-}" ]]; then
        p="${m#:}"; echo "e: file:///x/native/${p//://}/src/desktopTest/A.kt:3:5 Unresolved reference 'KitTrayAction'."
        echo "> Task $a FAILED"; echo "Execution failed for task '$a'."; rc=1
      fi ;;
  esac
done
exit $rc
STUB
chmod +x "$R/stub_gradle"
cdt=(env OC_GRADLE="$R/stub_gradle" native/tool/qa/compile_desktop_tests.sh)
expect "G0-07 compile desktop tests: lists only modules with desktop test sources" 0 native/tool/qa/compile_desktop_tests.sh --print
expect_out "G0-07 compile desktop tests: :ui:kit listed" $'^module\t:ui:kit$'
expect_out "G0-07 compile desktop tests: :core:common listed (commonTest)" $'^module\t:core:common$'
expect "G0-08 compile desktop tests: every module compiles" 0 "${cdt[@]}"
expect_out "G0-08 compile desktop tests: says so" 'all 2 modules compiled'
expect "G0-09 compile desktop tests: a module whose tests do not compile fails" 1 env STUB_BREAK=:ui:kit "${cdt[@]}"
expect_out "G0-09 compile desktop tests: names the module" "FAIL :ui:kit: desktop test sources do not compile"
expect_out "G0-09 compile desktop tests: shows the compiler error" "ui/kit/src/desktopTest/A.kt:3:5 Unresolved reference"
expect "G0-10 compile desktop tests: a module whose task never ran fails" 1 env STUB_SKIP=:core:common "${cdt[@]}"
expect_out "G0-10 compile desktop tests: names it" "FAIL :core:common: compileTestKotlinDesktop did not run"
expect "G0-11 compile desktop tests: Gradle that runs nothing is 'could not run'" 2 env OC_GRADLE=false native/tool/qa/compile_desktop_tests.sh

expect "GATES review: offline regression suite" 0 python3 "$TOOL_SRC/test/test_gates_review.py"

echo
echo "native/tool self-tests: $pass passed, $fail failed"
((fail)) && printf '  failed: %s\n' "${failed[@]}"
((fail == 0))
