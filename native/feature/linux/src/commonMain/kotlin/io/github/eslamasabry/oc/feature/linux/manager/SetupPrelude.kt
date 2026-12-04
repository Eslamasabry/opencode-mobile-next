package io.github.eslamasabry.oc.feature.linux.manager

import io.github.eslamasabry.oc.engine.runtime.components.SetupPrelude

/**
 * The setup prelude, shared with `:engine:runtime` ([SetupPrelude.SCRIPT]: POSIX sh helpers `oc_stage`,
 * `oc_apt_install`, `oc_apt_repair`, `oc_apt_update`, `oc_apt_run`, …). A package job runs after it so its progress
 * is the same `::oc stage` / `::oc percent` stream phone setup uses.
 */
internal const val SETUP_PRELUDE: String = SetupPrelude.SCRIPT
