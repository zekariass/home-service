import type { Schema } from "@home-service/api-client";

/** The name in the language, else in English, else the reference name. */
export function localizedName(names: Schema<"LocalizedNames">, language: string, reference: string): string {
  return names.find((name) => name.language === language)?.text ?? names.find((name) => name.language === "en")?.text ?? reference;
}
