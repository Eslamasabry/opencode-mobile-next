# Geist fonts in `:ui:kit`

Copied byte for byte from the Flutter app's `assets/fonts/geist/` (plan 06 §4.4). Licence: SIL Open Font License 1.1,
shipped as `src/commonMain/composeResources/files/licenses/geist_ofl.txt`.

| Kit resource (`src/commonMain/composeResources/font/`) | Flutter source | SHA-256 |
|---|---|---|
| `geist_variable.ttf` | `Geist-Variable.ttf` | `cdcc4815cbf5f9882fa74e48f8ab410a0495781a58ff7316570f664e7e987753` |
| `geist_italic_variable.ttf` | `Geist-Italic-Variable.ttf` | `c5db6397dae7993afb72e397277c5a5308ba32de010eb19ec2b8b73f5e9d3ec4` |
| `geist_mono_variable.ttf` | `GeistMono-Variable.ttf` | `0e1af3f507a1c8dfbb03d13ffad585834cd45ed7ccb78c756c7ce7873d180d30` |
| `geist_mono_italic_variable.ttf` | `GeistMono-Italic-Variable.ttf` | `e5800990ff5069667f4ff0a5dc582b260597e0adc022a887d9d103fc4cdd2cf2` |
| `files/licenses/geist_ofl.txt` | `OFL.txt` | `c683bfbcc7e087f5d37a54ef628f10387c451a83ddc459b151403a164ac46c90` |

This file sits outside `composeResources/font/` because the resource generator accepts font files only there.

# IBM Plex Sans Arabic in `:ui:kit`

The sans face of the Arabic locale (owner decision 2026-11-29; `rememberKitFonts(arabic = true)`). Four static
weights, copied byte for byte from `google/fonts` `ofl/ibmplexsansarabic`. Licence: SIL Open Font License 1.1,
shipped as `src/commonMain/composeResources/files/licenses/ibm_plex_sans_arabic_ofl.txt`.

| Kit resource (`src/commonMain/composeResources/`) | `google/fonts` source | SHA-256 |
|---|---|---|
| `font/ibm_plex_sans_arabic_regular.ttf` | `IBMPlexSansArabic-Regular.ttf` | `6f611412270a132bbac838da9259d4c68569b4175f3b3b8fa3fa36a30b56dab9` |
| `font/ibm_plex_sans_arabic_medium.ttf` | `IBMPlexSansArabic-Medium.ttf` | `b8363ab9f733dfa4f8e96b8b2102c24b5cf4110fb96d1d3d9a9412f6fb49cf74` |
| `font/ibm_plex_sans_arabic_semibold.ttf` | `IBMPlexSansArabic-SemiBold.ttf` | `597bd5502e5997be4414e4c9c88834b30ff3784250c84f20bce2b20e53ebd467` |
| `font/ibm_plex_sans_arabic_bold.ttf` | `IBMPlexSansArabic-Bold.ttf` | `691e0c891a38637ae6bbdb69700f8042cb0724a137bee615068ffdb92244f61f` |
| `files/licenses/ibm_plex_sans_arabic_ofl.txt` | `OFL.txt` | `7e6b2818edbd8f6a01ae80641cc8f16a51080d08fb4e532be3a0b6f74adb07da` |

Weights map to the nearest face at or below them: 400 Regular, 500 Medium, 600 and 650 SemiBold, 700 to 800 Bold.
The family has no italic, so the italic slots reuse the upright faces.
