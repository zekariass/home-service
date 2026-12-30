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
  /** Market chip: 36 high (the Small button height). No variable in the file. */
  chipMinHeight: 36,
  /** Category tile: 76 wide, with a 56 icon tile. No variable in the file. */
  categoryTileWidth: 76,
  categoryIconTile: 56,
  /** Welcome illustration placeholder: 150 high. No variable in the file. */
  welcomeIllustrationHeight: 150,
  /** Skeleton bars (States, "Loading skeleton · home"): heights 20, 16, 14 and 12, circle 40. */
  skeletonTitle: space[20],
  skeletonLine: space[16],
  skeletonSubtitle: 14,
  skeletonCaption: space[12],
  skeletonCircle: space[40],
  /** Skeleton bar corner radius: 8. No radius variable of that value in the file. */
  skeletonRadius: space[8],
  /** Secondary button and selected chip border: 1.5. No variable in the file. */
  secondaryBorder: 1.5,
  /** OTP cell: 48 wide, 56 high. No variable for 56 in the file. */
  otpCellWidth: space[48],
  otpCellHeight: 56,
  /** List item: 56 minimum height. No variable in the file. */
  listItemMinHeight: 56,
  /** Avatar, Large: 64. */
  avatarLarge: space[64],
  /** Chip: 40 minimum height. */
  chipHeight: space[40],
  /** Checkbox: 24, inside a 48 touch row. */
  checkbox: size.iconLg,
  /** Map placeholder of the address form, and the locked-out illustration: 160 high. No variable in the file. */
  illustrationHeight: 160,
  /** Field border when focused or in error: 2. */
  emphasisBorder: 2,
  /** Status chip: 10 at the end (8 at the icon side). No variable of that value in the file. */
  chipEndPadding: 10,
  /** Visit row date tile: 52 square, corner 10. No variables of those values in the file. */
  dateTile: 52,
  dateTileRadius: 10,
  /** Avatar, Medium: 40. */
  avatarMedium: space[40],
  /** Check-in code digit box: 56 wide, 64 high. No variable for 56 in the file. */
  codeDigitWidth: 56,
  codeDigitHeight: space[64],
  /** Tab indicator: 3 high, corner 2. No variables of those values in the file. */
  tabIndicator: 3,
  tabIndicatorRadius: 2,
  /** The check-in QR code's side, quiet zone included. Large enough for a provider's phone camera at arm's length. */
  qrSide: 232,
  /** Visit-day step marker: 20. No variable in the file. */
  stepDot: space[20],
  /** Completion photo thumbnail: 96. No variable in the file. */
  completionPhoto: 96,
  /** Mobile-money prompt countdown ring (Figma 15:631): 112 across, a 4 px border. No variables of those values in the file. */
  countdownRing: 112,
  countdownRingBorder: space[4],
  /** Checkout state illustration placeholder (Figma 27:2066): 150 high, as the welcome one. No variable in the file. */
  stateIllustrationHeight: 150,
  /** Payment method row (Figma 15:629): 64 minimum height, a 40 logo slot. */
  methodRowMinHeight: space[64],
  methodLogo: space[40],
  /** Bottom sheet handle (Figma 27:2013): 40 wide, 4 high. */
  sheetHandleWidth: space[40],
  sheetHandleHeight: space[4],
} as const;

/** Skeletons are drawn at 70 % opacity on the disabled background. */
export const SKELETON_OPACITY = 0.7;
