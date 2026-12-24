// Fixed sizes of the Figma components (Components page). Where the file's Spacing collection
// has a variable of that value it is used; the others have no variable in the file yet (a gap
// to raise with the design-tokens package), so they are named here once instead of repeated
// as bare numbers.
import { size, space } from '@home-service/design-tokens';

export const componentSize = {
  /** App bar, Root and Back types: 56 high. No variable in the file. */
  appBarHeight: 56,
  /** Bottom navigation bar: 64 high. */
  bottomNavigationHeight: space[64],
  /** One bottom navigation item: 68 wide. No variable in the file. */
  bottomNavigationItemWidth: 68,
  /** Empty state illustration circle: 72. No variable in the file. */
  emptyIllustration: 72,
  /** Error state illustration circle: 80. No variable in the file. */
  errorIllustration: 80,
  /** Option card icon tile: 40. */
  optionIconTile: space[40],
  /** Option card radio: 24, the large icon size. */
  radio: size.iconLg,
} as const;
