# Vole Design System (`DESIGN.md`)

**Contract:** Hallmark Anti-AI-Slop Floor × Atelier v3.1 Warm Paper.
Every screen in `com.aarush.vole` must obey these tokens and negative rules so the app reads like an authored, spacious Apple HIG mobile instrument—never a vibe-coded dark-mode template.

## 1. Color Tokens (`VoleTokens`)

| Token | Light | Dark | Role |
| :--- | :--- | :--- | :--- |
| `paper` | `#FAF8F5` | `#11100F` | Primary screen canvas (warm alabaster / warm obsidian) |
| `surface` | `#FFFFFF` | `#1A1917` | Elevated interactive sheets (Approval Sheet, Composer, Bottom Sheets) |
| `surfaceSubtle` | `#F1EDE6` | `#24221F` | User message bubble & subtle input fill |
| `ink` | `#1A1816` | `#F5F2EC` | Primary typography & primary solid CTA |
| `muted` | `#5F5A54` | `#A8A29A` | Secondary copy, timestamps, metadata |
| `hairline` | `#E6E1D8` | `#2E2B27` | Crisp `1dp` structural dividers (replaces boxed cards) |
| `accent` | `#BF4329` | `#E0654A` | Single brand accent (terracotta) |
| `accentAccessible` | `#A93820` | `#E0654A` | High-contrast accent (`≥5.1:1` on light `#F1EDE6` banners) |
| `danger` | `#B3261E` | `#F25C54` | Destructive actions & Kill Switch (`#11100F` text on dark `#F25C54`) |

## 2. Typography & Spacing Rhythm

- **Display / headings:** `Bricolage Grotesque` (`res/font/bricolage_grotesque.ttf`).
- **Body / UI:** `IBM Plex Sans` (`res/font/ibm_plex_sans_regular.ttf`, `ibm_plex_sans_medium.ttf`).
- **Code / IDs / metrics:** `IBM Plex Mono` (`res/font/ibm_plex_mono_regular.ttf`).
- **Horizontal page margin:** `24dp` (`PageMargin`) across every screen.
- **Section breathing room:** `28dp` (`SectionGap`) between major screen bands.
- **List row padding:** `20dp` (`RowPaddingV`) vertical padding separated by `1dp` hairlines.
- **Radii:** `8dp` (`RadiusControl`) on controls, `14dp` (`RadiusCard`) on elevated surfaces.
- **Touch targets:** Minimum `48dp` height/size on every interactive control.
- **Text measure:** Max 2 lines per list preview; no wall-of-text descriptions inside rows.

## 3. Anti-AI-Slop Banned Patterns

1. **No card-in-card nesting** or dark-mode boxes wrapping every row.
2. **No rainbow status pills** (`AUTO SAFE`, `ACTIVE`, `PAIRED`, `GATED`) slapped on every item—use calm inline typography and reserve color strictly for `Accent` when attention is actually needed.
3. **No raw emoji as UI icons** (`⏳`, `✓`, `●`)—use single-weight vector icons (`Icons.Outlined.*` or custom Compose `Canvas`).
4. **No purple/indigo gradients, glow patches, or decorative fake stats.**
5. **No single italicized accent word** inside a roman display heading.
6. **Zero hardcoded hex colors** inside screen composables—reference `VoleTokens` exclusively.

## 4. Compose Performance Rules

- Annotate UI state models `@Immutable` to guarantee Compose skippability.
- Provide stable `key` and `contentType` on every `LazyColumn` item block.
- Keep `OkHttpClient`, `Json`, and `VaultStore` as app-scoped singletons in `VoleApp` rather than instantiating them inside `MainActivity.onCreate`.
