package io.github.eslamasabry.oc.engine.runtime.install

import io.github.eslamasabry.oc.engine.runtime.components.SetupPrelude

/**
 * Port of lib/builtin/setup/setup_scripts.dart (`withSetupPrelude`, `combinedCheckScript`, `parseCombinedChecks`) and
 * lib/builtin/setup/component_updates.dart (`componentUpdatePrelude`): the shell helpers every install script runs with
 * (`oc_stage`, `oc_version`, the resumable checked `oc_download`, apt helpers, and the journaled `oc_update_activate` /
 * `oc_update_recover` / `oc_update_commit`). [SETUP] is the shared prelude with the #164 dpkg rights fix;
 * [COMPONENT_UPDATE] stays verbatim. POSIX `sh` (Ubuntu's dash).
 */
public object InstallPrelude {
    /** Shared setup prelude ([SetupPrelude.SCRIPT], with the #164 dpkg rights fix). Defines functions only. */
    public const val SETUP: String = SetupPrelude.SCRIPT

    /** Flutter `componentUpdatePrelude`: pinned component activation journals (`*.oc-pending`, `*.oc-good`). */
    public const val COMPONENT_UPDATE: String = """oc_update_exists() { [ -e "${'$'}1" ] || [ -L "${'$'}1" ]; }
oc_update_failure() {
  echo '[oc] A component update could not be restored. Run setup again.' >&2
  return 1
}
oc_update_target_ok() {
  case "${'$'}1" in /*) [ "${'$'}1" != / ] ;; *) return 1 ;; esac
}
oc_update_recover() (
  oc_update_target_ok "${'$'}1" || { oc_update_failure; exit 1; }
  oc_target=${'$'}1
  oc_pending="${'$'}oc_target.oc-pending"
  oc_good="${'$'}oc_target.oc-good"
  oc_update_exists "${'$'}oc_pending" || exit 0
  [ -f "${'$'}oc_pending" ] && [ ! -L "${'$'}oc_pending" ] || { oc_update_failure; exit 1; }
  oc_state=${'$'}(cat "${'$'}oc_pending") || { oc_update_failure; exit 1; }
  case "${'$'}oc_state" in
    existing)
      if oc_update_exists "${'$'}oc_good"; then
        rm -rf -- "${'$'}oc_target" || { oc_update_failure; exit 1; }
        mv -T -- "${'$'}oc_good" "${'$'}oc_target" || { oc_update_failure; exit 1; }
      else
        # Either publication had not moved the old target yet, or a previous
        # recovery restored it and was interrupted before clearing the marker.
        oc_update_exists "${'$'}oc_target" || { oc_update_failure; exit 1; }
      fi ;;
    new)
      rm -rf -- "${'$'}oc_target" || { oc_update_failure; exit 1; } ;;
    *) oc_update_failure; exit 1 ;;
  esac
  sync -f "${'$'}(dirname "${'$'}oc_target")" 2>/dev/null || { oc_update_failure; exit 1; }
  rm -f -- "${'$'}oc_pending" || { oc_update_failure; exit 1; }
  # The restored target was flushed before this commit point. Repeating an
  # old marker after a power loss remains safe; power-loss qualification is
  # separate from the process-interruption proof.
  sync -f "${'$'}(dirname "${'$'}oc_target")" 2>/dev/null || true
)
oc_update_activate() (
  [ "${'$'}#" = 2 ] && oc_update_target_ok "${'$'}1" && oc_update_target_ok "${'$'}2" &&
    [ "${'$'}1" != "${'$'}2" ] || { oc_update_failure; exit 1; }
  oc_target=${'$'}1 oc_candidate=${'$'}2
  oc_pending="${'$'}oc_target.oc-pending"
  oc_good="${'$'}oc_target.oc-good"
  oc_update_recover "${'$'}oc_target" || exit 1
  oc_update_exists "${'$'}oc_candidate" || { oc_update_failure; exit 1; }
  # No journal is active here, so the current target is still the last good
  # install even if preparation stops while removing an older backup.
  rm -rf -- "${'$'}oc_good" || { oc_update_failure; exit 1; }
  oc_state=new
  oc_update_exists "${'$'}oc_target" && oc_state=existing
  (umask 077; printf '%s\n' "${'$'}oc_state" > "${'$'}oc_pending.new") || { oc_update_failure; exit 1; }
  sync -f "${'$'}oc_pending.new" 2>/dev/null || { oc_update_failure; exit 1; }
  mv -T -- "${'$'}oc_pending.new" "${'$'}oc_pending" || { oc_update_failure; exit 1; }
  sync -f "${'$'}(dirname "${'$'}oc_target")" 2>/dev/null || { oc_update_failure; exit 1; }
  if [ "${'$'}oc_state" = existing ]; then
    mv -T -- "${'$'}oc_target" "${'$'}oc_good" || { oc_update_failure; exit 1; }
  fi
  mv -T -- "${'$'}oc_candidate" "${'$'}oc_target" || { oc_update_failure; exit 1; }
)
oc_update_commit() (
  oc_update_target_ok "${'$'}1" || { oc_update_failure; exit 1; }
  oc_target=${'$'}1
  oc_pending="${'$'}oc_target.oc-pending"
  [ -f "${'$'}oc_pending" ] && [ ! -L "${'$'}oc_pending" ] &&
    oc_update_exists "${'$'}oc_target" || { oc_update_failure; exit 1; }
  # Caller has probed the active program, not merely the staging candidate.
  # Flush all target changes before deleting the recovery receipt.
  sync -f "${'$'}oc_target" 2>/dev/null &&
    sync -f "${'$'}(dirname "${'$'}oc_target")" 2>/dev/null || { oc_update_failure; exit 1; }
  rm -f -- "${'$'}oc_pending" || { oc_update_failure; exit 1; }
  sync -f "${'$'}(dirname "${'$'}oc_target")" 2>/dev/null || true
  # Keep one .oc-good generation. Multi-target callers commit code before
  # the launch link: a killed link commit can always return to usable code.
)
"""

    /** Flutter `withSetupPrelude`: [script] as the job runs it, after both preludes. */
    public fun withPrelude(script: String): String = SETUP + COMPONENT_UPDATE + script

    /**
     * Flutter `combinedCheckScript`: every check in its own subshell, marked where it starts and how it ended, so one
     * proot start answers them all.
     */
    public fun combinedCheckScript(checks: Map<String, String>): String =
        buildString {
            for ((id, check) in checks) {
                append("printf '\\n::oc-check-begin %s\\n' '").append(id).append("'\n")
                append("(\n")
                append(check.trimEnd()).append('\n')
                append(") 2>/dev/null </dev/null\n")
                append("printf '\\n::oc-check-end %s %s\\n' '").append(id).append("' \"${'$'}?\"\n")
            }
        }

    /** One check's result: whether it passed and the version on its last non-empty line. */
    public data class CheckResult(val ok: Boolean, val version: String?)

    /** Flutter `parseCombinedChecks`: a check with no end marker (the script died) did not pass and is absent. */
    public fun parseCombinedChecks(output: String): Map<String, CheckResult> {
        val results = linkedMapOf<String, CheckResult>()
        var current: String? = null
        var lines = mutableListOf<String>()
        for (raw in output.split('\n')) {
            val line = raw.trimEnd()
            if (line.startsWith("::oc-check-begin ")) {
                current = line.removePrefix("::oc-check-begin ").trim()
                lines = mutableListOf()
                continue
            }
            if (line.startsWith("::oc-check-end ")) {
                val parts = line.removePrefix("::oc-check-end ").trim().split(' ')
                if (parts.size == 2 && parts[0] == current) {
                    val version = lines.lastOrNull { it.isNotBlank() }?.trim()
                    results[current] = CheckResult(ok = parts[1] == "0", version = version?.ifEmpty { null })
                }
                current = null
                continue
            }
            if (current != null) lines += line
        }
        return results
    }
}
