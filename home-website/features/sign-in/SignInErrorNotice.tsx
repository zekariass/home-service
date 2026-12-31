import { createTranslator, type Locale } from "@home-service/i18n/website";

import { Notice } from "@/components/ui/ui";

import type { SignInFormState } from "./outcome";

/** A sign-in error that is not about one field, with the error reference when there is one. */
export function SignInErrorNotice({ locale, state }: { locale: Locale; state: SignInFormState }) {
  const t = createTranslator(locale, "websiteSignIn");
  let message: string;
  switch (state.error) {
    case "tooManyCodes":
      message = state.minutes === null ? t("errors.tooManyCodesLater") : t("errors.tooManyCodes", { minutes: state.minutes });
      break;
    case null:
      return null;
    default:
      message = t(`errors.${state.error}`, { length: 0 });
  }
  return (
    <Notice tone="danger" role="alert">
      <p>{message}</p>
      {state.reference !== null && <p>{t("errors.reference", { reference: state.reference })}</p>}
    </Notice>
  );
}
