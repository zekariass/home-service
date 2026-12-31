import "server-only";

import type { Locale } from "@home-service/i18n/admin";
import { cookies } from "next/headers";
import { cache } from "react";

import { LOCALE_COOKIE, resolveLocale } from "./locale";

/** The console's language for this request, from its cookie. */
export const getLocale = cache(async (): Promise<Locale> => resolveLocale((await cookies()).get(LOCALE_COOKIE)?.value));
