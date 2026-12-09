# Vole Design System (`DESIGN.md`)

**Contract:** Hallmark Anti-AI-Slop Floor × Atelier v3.1 Warm Paper.
Every screen in `com.aarush.vole` must obey these tokens and negative rules so the app reads like an authored, spacious Apple HIG mobile instrument—never a vibe-coded dark-mode template.

## 1. Color Tokens (`VoleTokens`)

| Token | Hex | Role |
| :--- | :--- | :--- |
| `Paper` | `#FAF8F5` | Primary screen canvas (warm alabaster) |
| `Surface` | `#FFFFFF` | Elevated interactive sheets only (Approval Sheet, Composer) |
| `SurfaceSubtle` | `#F1EDE6` | User message bubble & subtle input fill |
| `Ink` | `#1A1816` | Primary typography & primary solid CTA (>15:1 on Paper) |
| `Muted` | `#5F5A54` | Secondary copy, timestamps, metadata (>6.2:1 on Paper) |
| `Hairline` | `#E6E1D8` | Crisp `1dp` structural dividers (replaces boxed cards) |
| `Accent` | `#C84B31` | Single brand accent (terracotta: active nav, warnings, Kill Switch) |

## 2. Spacing & Rhythm (Extremely Spacious)

- **Horizontal page margin:** `24dp` across every screen.
- **Section breathing room:** `32dp` between major screen bands.
- **List row padding:** `20dp` vertical padding separated by `1dp` hairlines (no boxed cards around list items).
- **Touch targets:** Minimum `48dp` height on every primary action button and navigation item.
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
