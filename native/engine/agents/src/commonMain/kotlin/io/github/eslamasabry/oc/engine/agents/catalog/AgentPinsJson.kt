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
        "version": "2.4.3",
        "executable": "opencode",
        "launchArgs": [
          "serve",
          "--hostname",
          "127.0.0.1"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.4.3.tgz",
            "sha256": "b6310e052c3403902f637f4a56890afe4e7d570fe131f153b198006d711741a3",
            "format": "tarGz",
            "member": "package/bin/opencode",
            "downloadBytes": 127961794,
            "installedBytes": 270060536
          },
          "x64": {
            "url": "https://registry.npmjs.org/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.4.3.tgz",
            "sha256": "802cd5f4e1a974380b3cb2fa6c2f087374fd1f0ec971891ab694d45389ba7ae0",
            "format": "tarGz",
            "member": "package/bin/opencode",
            "downloadBytes": 129808108,
            "installedBytes": 275695792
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
        "version": "0.172.0",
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
            "url": "https://github.com/openai/codex/releases/download/rust-v0.172.0/codex-package-aarch64-unknown-linux-musl.tar.gz",
            "sha256": "faf17b8071927f33346a805dc8cb45de4e08c0d75cf0e5e68cecddca28b8861e",
            "format": "tarGz",
            "member": "bin/codex",
            "downloadBytes": 201917755,
            "installedBytes": 521575724
          },
          "x64": {
            "url": "https://github.com/openai/codex/releases/download/rust-v0.172.0/codex-package-x86_64-unknown-linux-musl.tar.gz",
            "sha256": "63e3b00065ed7f62166d0522e17f663cb866a31d80d03e63365482ed34a1d991",
            "format": "tarGz",
            "member": "bin/codex",
            "downloadBytes": 200434347,
            "installedBytes": 527693622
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
        "version": "1.5.20",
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
            "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/linux-arm/cli_linux_arm64.tar.gz",
            "sha256": "561694715657ff8d3e790fd723de0a5e8be624e95f8b839f171cbafdf334ab9b",
            "format": "tarGz",
            "member": "antigravity",
            "downloadBytes": 94461381,
            "installedBytes": 263738080
          },
          "x64": {
            "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/linux-x64/cli_linux_x64.tar.gz",
            "sha256": "7a29d559fed896471a846e067023eee84e4bed60654f1dd0c9e00f70671565eb",
            "format": "tarGz",
            "member": "antigravity",
            "downloadBytes": 103733851,
            "installedBytes": 281662176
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
        "version": "0.71.1",
        "executable": "gemini",
        "launchArgs": [
          "--acp"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.71.1.tgz",
            "sha256": "3381cebd8a58b43ab161fd9302d5b1f097ab2eb010278176e8afd3533d1c98bc",
            "format": "npmTarGz",
            "member": "package/bundle/gemini.js",
            "downloadBytes": 25000409,
            "installedBytes": 121875875
          },
          "x64": {
            "url": "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.71.1.tgz",
            "sha256": "3381cebd8a58b43ab161fd9302d5b1f097ab2eb010278176e8afd3533d1c98bc",
            "format": "npmTarGz",
            "member": "package/bundle/gemini.js",
            "downloadBytes": 25000409,
            "installedBytes": 121875875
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
        "version": "0.29.1",
        "executable": "qwen",
        "launchArgs": [
          "--acp"
        ],
        "signInArgs": [],
        "artifacts": {
          "arm64": {
            "url": "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.29.1.tgz",
            "sha256": "42b8cd2949aaf6ae4940fcd85fee17b3674372b8505fecf36f75d1c4b65cdf21",
            "format": "npmTarGz",
            "member": "package/cli-entry.js",
            "downloadBytes": 45077794,
            "installedBytes": 163665387
          },
          "x64": {
            "url": "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.29.1.tgz",
            "sha256": "42b8cd2949aaf6ae4940fcd85fee17b3674372b8505fecf36f75d1c4b65cdf21",
            "format": "npmTarGz",
            "member": "package/cli-entry.js",
            "downloadBytes": 45077794,
            "installedBytes": 163665387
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
            "installedBytes": 264883192
          },
          "x64": {
            "url": "https://registry.npmjs.org/@kilocode/cli-linux-x64/-/cli-linux-x64-7.8.40.tgz",
            "sha256": "2f2237fac75e48e61fb0de99bc7ebf3bdb74a8005e9b005473c480a4f68a2cc9",
            "format": "tarGz",
            "member": "package/bin/kilo",
            "downloadBytes": 84743095,
            "installedBytes": 265853104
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
            "installedBytes": 164874536
          },
          "x64": {
            "url": "https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.76.tgz",
            "sha256": "b73a234182d54400a01b65a59b03f0b5ae58245914826ecf4656b4d775295438",
            "format": "tarGz",
            "member": "package/bin/cline",
            "downloadBytes": 55457056,
            "installedBytes": 164439520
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
        "version": "1.61.1",
        "executable": "goose",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "configure"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/aaif-goose/goose/releases/download/v1.61.1/goose-aarch64-unknown-linux-gnu.tar.gz",
            "sha256": "f1ce19c3358df0b0270c844908bb08f5ca246f64692c5b95aeecbaa783dd925f",
            "format": "tarGz",
            "member": "./goose",
            "downloadBytes": 64687700,
            "installedBytes": 200915560
          },
          "x64": {
            "url": "https://github.com/aaif-goose/goose/releases/download/v1.61.1/goose-x86_64-unknown-linux-gnu.tar.gz",
            "sha256": "f578c76447adf07f561201f1984318accc8f907f53e8bc07c350fe31b9c4264b",
            "format": "tarGz",
            "member": "./goose",
            "downloadBytes": 63657571,
            "installedBytes": 214157336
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
        "version": "19.4.0",
        "executable": "omp",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/can1357/oh-my-pi/releases/download/v19.4.0/omp-linux-arm64",
            "sha256": "3a4a9be722fcec4831627c53afa1fc69ab18cbe8f3a98b1f3a8b5122425ddec4",
            "format": "executable",
            "member": null,
            "downloadBytes": 271830008,
            "installedBytes": 271830008
          },
          "x64": {
            "url": "https://github.com/can1357/oh-my-pi/releases/download/v19.4.0/omp-linux-x64",
            "sha256": "2f1c455f5c29d349608971fbb0f2b188e94868924fd447ef5107ac43209463f5",
            "format": "executable",
            "member": null,
            "downloadBytes": 331659440,
            "installedBytes": 331659440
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
        "version": "0.0.18",
        "executable": "fx",
        "launchArgs": [
          "acp"
        ],
        "signInArgs": [
          "login"
        ],
        "artifacts": {
          "arm64": {
            "url": "https://github.com/vercel-labs/fx/releases/download/v0.0.18/fx-linux-aarch64.tar.gz",
            "sha256": "432a343b7d0fb15dce454ab1e100401df1ee4f01fb1e689a64557e6b9a57ece5",
            "format": "tarGz",
            "member": "fx",
            "downloadBytes": 4933958,
            "installedBytes": 7426536
          },
          "x64": {
            "url": "https://github.com/vercel-labs/fx/releases/download/v0.0.18/fx-linux-x86_64.tar.gz",
            "sha256": "e4912040c1fb2a1cda4162fd8f40fc66aa80a1a0a306af6332b5426bdcac99b6",
            "format": "tarGz",
            "member": "fx",
            "downloadBytes": 5167171,
            "installedBytes": 9561776
          }
        }
      }
    }
  ]
}
"""
