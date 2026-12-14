package io.github.eslamasabry.oc.engine.agents.catalog

// A byte-for-byte copy of native/engine/agents/pins/agent-pins.json, which is the source of truth (hand-owned since
// 2026-11-13). Edit the JSON (only with an app release, S3-PINS) and paste it here; AgentPinsParityTest fails when
// the two differ.
internal const val AGENT_PINS_JSON: String = """{
  "schema": 1,
  "source": "lib/domain/agent_catalog.dart _builtInCatalog(), lib/builtin/agents/paseo_scripts.dart, lib/paseo/tested_versions.dart (copied verbatim; a pin moves only with an app release)",
  "paseo": {
    "version": "0.18.2",
    "packageLockSha256": "fd95c1de6d26363a6d858b37462bd3f32f799c6deb1baf21eb90397e27371618",
    "cliSha256": "2b761f40e5a6416e4aaa733f38a47d5a4639b42cc1f88fc060256d2c4ed8cf94",
    "payloadSha256": "5b619afde7354a76582b5fb969e346e88d49cc13a602b9a7e5812781665693cc",
    "codeTreeSha256": "b07b287e2ce058586ea652c3b1759bad7c269bfbe612e7ee778cd2043aa7f5d5"
  },
  "node": {
    "version": "v24.23.0",
    "sha256": {
      "arm64": "bf65da170e4379961830989f2ae8e56cc537797ff836568da955ea66a267a7fd",
      "x64": "87245483164e626bcc267117435d5642609c53df37a26cc51d9545cc9956b49a"
    }
  },
  "claudeCodeTestedVersions": [
    "2.1.283",
    "2.1.294",
    "2.1.316",
    "2.1.319",
    "2.1.321",
    "2.1.325",
    "2.1.327",
    "2.1.330",
    "2.1.333"
  ],
  "paseoTestedVersions": [
    "0.9.2",
    "0.11.2",
    "0.12.0",
    "0.13.2",
    "0.14.0",
    "0.15.3",
    "0.15.4",
    "0.16.1",
    "0.17.3",
    "0.18.2"
  ],
  "agents": [
    {
      "id": "opencode2",
      "name": "OpenCode 2",
      "route": "opencode2",
      "providerId": "opencode",
      "signInMethod": "apiKeyHost",
      "recipe": {
        "version": "2.5.1",
        "executable": "opencode",
        "launchArgs": [
          "serve",
          "--hostname",
          "127.0.0.1"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.5.1.tgz",
            "sha256": "c9d41425539eb25d55270ef97ab8ea24275f533d34d2eb08ce7101fb41207b14",
            "format": "tarGz",
            "member": "package/bin/opencode",
            "downloadBytes": 131421417,
            "installedBytes": 267832551
          },
          "x64": {
            "url": "https://registry.npmjs.org/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.5.1.tgz",
            "sha256": "a8899a01c7a10c1d57d03796091e43d1d72d748b6b817c9b4806e83378e0ab53",
            "format": "tarGz",
            "member": "package/bin/opencode",
            "downloadBytes": 133651885,
            "installedBytes": 274344356
          }
        }
      }
    },
    {
      "id": "claude",
      "name": "Claude Code",
      "route": "paseoNative",
      "providerId": "claude",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "2.1.333",
        "executable": "claude",
        "launchArgs": [],
        "signInArgs": [
          "auth",
          "login",
          "--claudeai"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://downloads.claude.ai/claude-code-releases/2.1.333/linux-arm64/claude",
            "sha256": "98fbb6645712107686cffc5813b1cf9048611ebf5b7dcc2fe843cebf95ff75b2",
            "format": "executable",
            "member": null,
            "downloadBytes": 397076048,
            "installedBytes": 397076048
          },
          "x64": {
            "url": "https://downloads.claude.ai/claude-code-releases/2.1.333/linux-x64/claude",
            "sha256": "d8b4eb85b7df544a72d690779048ec5eff60c1475f00cdd4f73d0c473634967b",
            "format": "executable",
            "member": null,
            "downloadBytes": 414204472,
            "installedBytes": 414204472
          }
        }
      }
    },
    {
      "id": "codex",
      "name": "Codex",
      "route": "paseoNative",
      "providerId": "codex",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "0.177.4",
        "executable": "codex",
        "launchArgs": [
          "app-server"
        ],
        "signInArgs": [
          "login",
          "--device-auth"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/openai/codex/releases/download/rust-v0.177.4/codex-package-aarch64-unknown-linux-musl.tar.gz",
            "sha256": "708fa553af00bb0ced3695b4d461517a27274aa95bb0d4431061e71f962c0f94",
            "format": "tarGz",
            "member": "bin/codex",
            "downloadBytes": 193796687,
            "installedBytes": 496710084
          },
          "x64": {
            "url": "https://github.com/openai/codex/releases/download/rust-v0.177.4/codex-package-x86_64-unknown-linux-musl.tar.gz",
            "sha256": "5723c51c71532ed4b14f842a1378b1662ec893164613f639aa61a6bdb13248e9",
            "format": "tarGz",
            "member": "bin/codex",
            "downloadBytes": 191915980,
            "installedBytes": 497711630
          }
        }
      }
    },
    {
      "id": "antigravity",
      "name": "Antigravity",
      "route": "acpPaseo",
      "providerId": "antigravity",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "1.5.30",
        "executable": "agy",
        "launchArgs": [
          "acp",
          "--disable-telemetry"
        ],
        "signInArgs": [
          "acp",
          "--login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-arm/cli_linux_arm64.tar.gz",
            "sha256": "7e03cd5ba796e4ee2c961e3085a1fe6561e7bb554e5f27f4c7535171c33ed192",
            "format": "tarGz",
            "member": "antigravity",
            "downloadBytes": 110842222,
            "installedBytes": 324162536
          },
          "x64": {
            "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-x64/cli_linux_x64.tar.gz",
            "sha256": "716f4af3c71492cb6b42a71bce39cce7f861c301f6919ba5348c295adb036060",
            "format": "tarGz",
            "member": "antigravity",
            "downloadBytes": 121189949,
            "installedBytes": 344859624
          }
        }
      }
    },
    {
      "id": "gemini",
      "name": "Gemini CLI",
      "route": "acpPaseo",
      "providerId": "gemini",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "0.73.0",
        "executable": "gemini",
        "launchArgs": [
          "--acp"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.73.0.tgz",
            "sha256": "e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0",
            "format": "npmTarGz",
            "member": "package/bundle/gemini.js",
            "downloadBytes": 20921719,
            "installedBytes": 98895589
          },
          "x64": {
            "url": "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.73.0.tgz",
            "sha256": "e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0",
            "format": "npmTarGz",
            "member": "package/bundle/gemini.js",
            "downloadBytes": 20921719,
            "installedBytes": 98895589
          }
        }
      }
    },
    {
      "id": "qwen",
      "name": "Qwen Code",
      "route": "acpPaseo",
      "providerId": "qwen",
      "signInMethod": "apiKeyHost",
      "recipe": {
        "version": "0.30.0",
        "executable": "qwen",
        "launchArgs": [
          "--acp"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.30.0.tgz",
            "sha256": "577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4",
            "format": "npmTarGz",
            "member": "package/cli-entry.js",
            "downloadBytes": 34244042,
            "installedBytes": 139686306
          },
          "x64": {
            "url": "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.30.0.tgz",
            "sha256": "577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4",
            "format": "npmTarGz",
            "member": "package/cli-entry.js",
            "downloadBytes": 34244042,
            "installedBytes": 139686306
          }
        }
      }
    },
    {
      "id": "kilo",
      "name": "Kilo",
      "route": "acpPaseo",
      "providerId": "kilo",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "7.8.40",
        "executable": "kilo",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "auth",
          "login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@kilocode/cli-linux-arm64/-/cli-linux-arm64-7.8.40.tgz",
            "sha256": "b26d388bd6e997a135f19b188ce275588c94d0b86163aafdd7e765150df7ddcb",
            "format": "tarGz",
            "member": "package/bin/kilo",
            "downloadBytes": 84132462,
            "installedBytes": 332194710
          },
          "x64": {
            "url": "https://registry.npmjs.org/@kilocode/cli-linux-x64/-/cli-linux-x64-7.8.40.tgz",
            "sha256": "2f2237fac75e48e61fb0de99bc7ebf3bdb74a8005e9b005473c480a4f68a2cc9",
            "format": "tarGz",
            "member": "package/bin/kilo",
            "downloadBytes": 84743095,
            "installedBytes": 333305074
          }
        }
      }
    },
    {
      "id": "cline",
      "name": "Cline",
      "route": "acpPaseo",
      "providerId": "cline",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "3.0.76",
        "executable": "cline",
        "launchArgs": [
          "--acp"
        ],
        "signInArgs": [
          "auth"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.76.tgz",
            "sha256": "fbbfc81d9a9d68f6e758b3402cd87bb7947b97a6868f0432350ab22ebb7490e1",
            "format": "tarGz",
            "member": "package/bin/cline",
            "downloadBytes": 55226022,
            "installedBytes": 167129192
          },
          "x64": {
            "url": "https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.76.tgz",
            "sha256": "b73a234182d54400a01b65a59b03f0b5ae58245914826ecf4656b4d775295438",
            "format": "tarGz",
            "member": "package/bin/cline",
            "downloadBytes": 55457056,
            "installedBytes": 166694166
          }
        }
      }
    },
    {
      "id": "goose",
      "name": "Goose",
      "route": "acpPaseo",
      "providerId": "goose",
      "signInMethod": "apiKeyHost",
      "recipe": {
        "version": "1.63.0",
        "executable": "goose",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "configure"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/aaif-goose/goose/releases/download/v1.63.0/goose-aarch64-unknown-linux-gnu.tar.gz",
            "sha256": "7b86555205552bd91c17d5e27c57adff5b4202b88194a177500ab57c5d363958",
            "format": "tarGz",
            "member": "./goose",
            "downloadBytes": 64782053,
            "installedBytes": 201024008
          },
          "x64": {
            "url": "https://github.com/aaif-goose/goose/releases/download/v1.63.0/goose-x86_64-unknown-linux-gnu.tar.gz",
            "sha256": "8d193e48ebb5deb9fe8f1f151b49127d04c7cfa8d174beb9084ab0c7e7f0842e",
            "format": "tarGz",
            "member": "./goose",
            "downloadBytes": 63763231,
            "installedBytes": 214247544
          }
        }
      }
    },
    {
      "id": "omp-acp",
      "name": "Oh My Pi",
      "route": "acpPaseo",
      "providerId": "omp-acp",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "19.6.0",
        "executable": "omp",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-arm64",
            "sha256": "dbb26b44da4a7ac87ce24fd83df46da4b735a43a9c873782c2fda9b29fb33172",
            "format": "executable",
            "member": null,
            "downloadBytes": 322948088,
            "installedBytes": 322948088
          },
          "x64": {
            "url": "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-x64",
            "sha256": "7e2a5ce837f9924b7f7f3fbd5f74577fdccf08f97e42876d4481472e27c26d7c",
            "format": "executable",
            "member": null,
            "downloadBytes": 325777584,
            "installedBytes": 325777584
          }
        }
      }
    },
    {
      "id": "fx",
      "name": "fx",
      "route": "acpPaseo",
      "providerId": "fx",
      "signInMethod": "browserOAuthHost",
      "recipe": {
        "version": "0.0.20",
        "executable": "fx",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/vercel-labs/fx/releases/download/v0.0.20/fx-linux-aarch64.tar.gz",
            "sha256": "cbe0e41a57e031d841f333a83ca18acc3dd0a33943ecbe91a428420a6adb72c8",
            "format": "tarGz",
            "member": "fx",
            "downloadBytes": 5620034,
            "installedBytes": 8034057
          },
          "x64": {
            "url": "https://github.com/vercel-labs/fx/releases/download/v0.0.20/fx-linux-x86_64.tar.gz",
            "sha256": "20bd61ac3d0558344d540f114d05088fc9f9f4cfeacfed394e785c9ac5af684a",
            "format": "tarGz",
            "member": "fx",
            "downloadBytes": 6112627,
            "installedBytes": 10779825
          }
        }
      }
    }
  ]
}
"""
