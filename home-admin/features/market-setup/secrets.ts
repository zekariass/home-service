/*
 * Credentials appear in market settings only as SecretReference: the name of a secret in the
 * secret manager (`markets/<market code>/...`) and optionally its key ID (markets.yaml
 * SecretReference). The console never asks for, sends or shows a secret's value. It renders a
 * settings document only after `withoutSecretValues`, so a property a SecretReference should not
 * have (a value, a token) is never shown, even if a response carried one.
 */

/** Whether a value is shaped as a SecretReference (an object with a `secretName`). */
function isSecretReference(value: unknown): value is { readonly secretName: unknown; readonly keyId?: unknown } {
  return typeof value === "object" && value !== null && !Array.isArray(value) && "secretName" in value;
}

/** The document with every SecretReference reduced to its `secretName` and `keyId`. */
export function withoutSecretValues(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(withoutSecretValues);
  if (isSecretReference(value)) {
    const reference: Record<string, unknown> = {};
    if (typeof value.secretName === "string") reference.secretName = value.secretName;
    if (typeof value.keyId === "string") reference.keyId = value.keyId;
    return reference;
  }
  if (typeof value === "object" && value !== null) {
    return Object.fromEntries(Object.entries(value).map(([name, item]) => [name, withoutSecretValues(item)]));
  }
  return value;
}

/** The document as indented JSON, for showing and as a draft's starting point, without secret values. */
export function settingsJson(content: unknown): string {
  return JSON.stringify(withoutSecretValues(content), null, 2);
}
