# @home-service/design-tokens

The design tokens every home-service app builds from: colour, spacing, radius, size, typography and elevation. They come from the owner-approved Figma file, so the customer website and app, the provider app and the admin console share one source.

## Source

| | |
|---|---|
| Figma file | key `o3uJHPhtwjYuePqhtAIzMx`, brand Direction A ("Hearth") |
| Pages | **Foundations** (variables, text styles, effect styles) and **Handoff**, section 2 "Tokens and styles" (frame widths, touch targets) |
| Taken on | 2026-12-24, after the owner approved every page of the file that day (this overrides the "In review" badges on its Cover page) |

`test/figma-export.ts` records what the file defined that day, read through the Figma Plugin API. The tests compare the tokens with it name for name, so a typo or a missing token fails.

| Figma | Here | Count |
|---|---|---|
| Variable collection **Primitives** (mode Value) | `palette` (`src/primitives.ts`), for example `palette.teal[700]` | 37 |
| Variable collection **Color** (mode Light, its only mode) | `color` (`src/color.ts`), for example `color.bg.brandPressed`, plus `colorAliases` (which primitive each one aliases) | 40 |
| Variable collection **Spacing** (mode Value) | `space`, `radius`, `size` (`src/dimension.ts`), for example `space[16]`, `radius['2xl']`, `size.touchMin` | 12 + 6 + 4 |
| Text styles `Latin/*` and `Ethiopic/*` | `textStyle.latin.*` and `textStyle.ethiopic.*` (`src/typography.ts`), for example `textStyle.ethiopic.bodyL`; ready for React Native as `nativeTextStyle.*` | 14 + 12 |
| Effect styles `Elevation/*` | `elevation` and `shadow` (`src/elevation.ts`): card, raised, overlay | 3 |
| Handoff: frame widths and touch target | `designWidth`, `size.touchMin` | 6, 1 |

Apps use the semantic colours (`color.*`), not `palette`. Figma's own rules from the Foundations page still apply: colour is never the only signal (status is colour, icon and label); clay (accent) is for illustration, brand moments and the "Illustrative" tag only, never next to status colours; danger red is for errors, destructive actions and SOS; body text is never below 13 px; the admin console uses the same tokens at compact density (`space[8]` and `space[12]` padding, Body S in tables).

## Using it

```ts
import { color, space, radius, nativeTextStyle, textStyle, toWebTextStyle, shadow } from '@home-service/design-tokens';

// React Native (Expo): lengths are density-independent pixels.
const card = { backgroundColor: color.bg.surface, padding: space[16], borderRadius: radius.lg, boxShadow: shadow.card };
const title = { color: color.text.primary, ...nativeTextStyle.ethiopic.titleM };

// Web, inline: the font stack, px sizes and em letter spacing.
const heading = { color: color.text.brand, ...toWebTextStyle(textStyle.latin.display) };
```

`textStyle.*` is the design's definition, not a platform style: its line height is a ratio (`lineHeightRatio: 1.5`) and its letter spacing is in em (`letterSpacingEm`). React Native reads `lineHeight` and `letterSpacing` as points, so use `nativeTextStyle.*` (or `toNativeTextStyle`) there and `toWebTextStyle` or the CSS on the web.

On the web, `tokens.css` sets every token as a CSS custom property on `:root`:

```ts
// app/layout.tsx (Next.js)
import '@home-service/design-tokens/tokens.css';
```

```css
.card { background: var(--color-bg-surface); padding: var(--space-16); border-radius: var(--radius-lg); box-shadow: var(--elevation-card); }
.title { font: var(--text-latin-title-m); letter-spacing: var(--letter-spacing-latin-title-m); }
```

The colour, space, radius and size properties have the names of Figma's web code syntax (`var(--color-bg-brand)`, `var(--hs-teal-700)`, `var(--space-16)`), so CSS copied from Figma Dev Mode works unchanged, and semantic colours refer to their primitive with `var()` as Figma aliases them. Figma has no code syntax for text and effect styles; `--font-family-*`, `--text-*` (the `font` shorthand), `--letter-spacing-*` and `--elevation-*` are this package's names. Overline's upper case is not in the CSS: add `text-transform: uppercase` with it. `cssVariables()` returns the same stylesheet as a string, and `cssVariableEntries()` the pairs, for example to feed a Tailwind theme.

`color.primary` is the old placeholder name, kept so the starter screens still build. It is `color.text.brand`; use that.

## Fonts

| Script | Languages | Family | Weights used | Fallback stack (web) |
|---|---|---|---|---|
| Latin | English, Afaan Oromo | **Figtree** | 400, 600, 700 | `system-ui, sans-serif` |
| Ethiopic | Amharic, Tigrinya | **Menbere** | 400, 600, 700 | Noto Sans Ethiopic (the font Design §13.2 names), Nyala, Kefa, Abyssinica SIL, `system-ui, sans-serif` |

Every Latin style has an Ethiopic twin at the same size and weight with a taller line height, except Overline (Ethiopic has no letter case: use Ethiopic Label S) and Amount (money amounts). Use the Ethiopic twin for Amharic and Tigrinya text.

This package names the fonts; it does not ship or load them, and no font files are committed. Both are on Google Fonts under the **SIL Open Font License 1.1**: Figtree by Erik Kennedy, Menbere by Aleme Tadesse and Sorkin Type (Eben Sorkin), whose Ethiopic subset covers Amharic and Tigrinya and also includes Latin. Noto Sans Ethiopic is OFL as well. The apps load them:

- **Next.js** (website, admin console): `next/font/google` (`Figtree`, `Menbere`, both variable fonts with the weights above). It self-hosts the files at build time. Pass `variable` and use `fontStack` or `--font-family-*` after it.
- **Expo** (customer and provider apps): `expo-font` with `@expo-google-fonts/figtree` and `@expo-google-fonts/menbere`. React Native picks a custom font by the name it was loaded under, usually one per weight (for example `Figtree_700Bold`). `nativeTextStyle.*` uses the family name and `fontWeight`, which suits an app that loads one family with every weight. For per-weight names use `toNativeTextStyle(textStyle.…, (family, weight) => loadedName)`: it then leaves out `fontWeight`, because a weight next to a single-weight family can make Android synthesise bold or fall back to the system font.

The provider app (P0.09) and the website (P1.W1) are the tasks that load them.

## Updating the tokens when the design changes

1. Read the changed variables and styles from the Figma file (Foundations page; Dev Mode, or the Figma MCP `get_variable_defs` and a read-only Plugin API script listing the collections, text styles and effect styles) and update `test/figma-export.ts` with what the file now says.
2. Change `src/` to match: a primitive in `primitives.ts`, an alias in `color.ts` (`colorAliases`), a length in `dimension.ts`, a style in `typography.ts` or `elevation.ts`. Keep Figma's names and order.
3. Run `npm run generate -w @home-service/design-tokens` to rewrite `tokens.css`, then `npm run test -w @home-service/design-tokens` and `npm run typecheck -w @home-service/design-tokens`. CI fails if `tokens.css` is stale.
4. If a contrast test fails, the new design has a pair below WCAG 2.2 AA: raise it with the designer rather than changing the colour here.

Update the "Taken on" date above.

## Checks

The tests check that every Figma variable, text style and effect style has its token with the same value and name; that semantic colours resolve to the primitives Figma aliases; that the text-on-background pairs the file's screens use meet WCAG 2.2 AA (4.5:1), the focus ring 3:1 and icons 3:1; that the spacing scale increases; that every Ethiopic style matches its Latin twin's size and weight with a taller line height; and that `tokens.css` matches the TypeScript values.

## Known gaps

- **No dark mode.** The Color collection has one mode, Light. The website and mobile starter screens follow the system colour scheme, and `color.primary` (now teal/700, `color.text.brand`) has poor contrast on a dark background: their greeting drops to about 2.5:1 on the website and 2.7:1 on mobile in dark mode, below the 3:1 for large text. Until the file defines a dark mode, apps should pin light mode.
- **Contrast below AA in the file.** These pairs, all on 12 to 17 px text (so the 3:1 large-text threshold does not apply), are below 4.5:1. The test lists them so a fix in the design shows up:

  | Pair | Ratio | Where the file uses it |
  |---|---|---|
  | text/tertiary on bg/canvas | 4.35 | Payment-link checkout, the Caption footnote |
  | text/tertiary on bg/subtle | 4.03 | Bottom sheet and map panel captions, admin console |
  | text/tertiary on bg/disabled | 3.61 | Customer mobile (2 layers; exempt if they are inactive controls) |
  | text/success on bg/success-subtle | 4.48 | Status, SLA and visit chips (Label S) |
  | text/warning on bg/warning-subtle | 4.39 | Status, SLA and offer chips (Label S), mobile-money prompt |

  The pairs were collected per text layer: its fill variable and the nearest ancestor's fill variable. That misses text drawn over a sibling layer rather than an ancestor, and it skips unbound fills: two raw text fills on the Components page (#000000, and #596663 on white) and text/primary over the 45% scrim on Customer mobile (6 layers). Those belong in a note to the designer.

- **No media-query breakpoints.** The Handoff page gives the widths the frames are drawn at (`designWidth`: mobile 360, iOS check 393, web 1440, 1024 and 390, admin 1440), not the widths at which a layout switches.
- **No motion tokens.** The file defines no durations or easings.
- **Ethiopic font is still an open question in the file.** Its Handoff page lists "Menbere vs Noto Sans Ethiopic" under open questions; the text styles use Menbere, so this package does, with Noto Sans Ethiopic first in the fallback stack.
