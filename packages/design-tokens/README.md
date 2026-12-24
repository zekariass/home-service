# @home-service/design-tokens

Design tokens shared by every home-service app: colour, spacing, radius and typography.

> **Placeholder.** The brand (name, colours and type) is owner decision **D3** (Plan §3.1), still open. Every value here is a neutral stand-in so that the apps share one set of token names now. Expect the values to change when D3 is decided; the names should stay.

**Owned by:** P0.07 created the package. Whichever task applies the brand once D3 is decided replaces the values.

## Using it

```ts
import { color, spacing, fontFamily, fontStack } from '@home-service/design-tokens';

// React Native: lengths are density-independent pixels.
const style = { padding: spacing.md, color: color.text, fontFamily: fontFamily.ethiopic };

// Web: add "px", and use the CSS font stack.
const css = { padding: `${spacing.md}px`, fontFamily: fontStack.ethiopic };
```

## Ethiopic script

Amharic and Tigrinya are written in Ethiopic script, and Design §13.2 requires fonts that render it correctly. `fontFamily.ethiopic` names **Noto Sans Ethiopic**, and `fontStack.ethiopic` adds system fonts that cover the script. This package names fonts but does not ship or load them: each app loads the font (P0.09 for the provider app, P1.W1 for the website).

## Checks

`npm run typecheck -w @home-service/design-tokens` and `npm run test -w @home-service/design-tokens`. The tests check that text colours meet WCAG 2.2 AA contrast (4.5:1) on their backgrounds, so a new placeholder or brand colour cannot quietly break it.

**Known gap: `color.primary` as text on a dark background.** The placeholder `color.primary` (`#1D5FBF`) has 6.1:1 contrast on white but only 3.4:1 on black, below AA. The website and mobile demo screens use it as text and both support dark mode, so their greeting fails contrast in dark mode. The tests don't cover primary-as-text or dark backgrounds yet. The values stay as they are until the Figma design tokens (D3) replace them; that task should add a dark-mode colour and extend the contrast test to it.
