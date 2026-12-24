"use client";

import { useActionState } from "react";

import { signInForDevelopment, type DevelopmentSignInState } from "@/app/actions";

import styles from "./sign-in.module.css";

const initialState: DevelopmentSignInState = { error: null };

/** The development-only sign-in placeholder's form (lib/session/development-session.ts). */
export function DevelopmentSignInForm({
  menuPermissions,
  labels,
}: {
  menuPermissions: readonly string[];
  labels: {
    title: string;
    body: string;
    displayName: string;
    permissions: string;
    permissionsHint: string;
    menuPermissions: string;
    noMenuPermissions: string;
    submit: string;
    invalidName: string;
    /** With a literal "{code}" where the rejected code goes. */
    invalidPermission: string;
  };
}) {
  const [state, action, pending] = useActionState(signInForDevelopment, initialState);
  const error =
    state.error === null ? null : state.error.kind === "name" ? labels.invalidName : labels.invalidPermission.replace("{code}", state.error.code);
  return (
    <form action={action} className={styles.form}>
      <div className={styles.formIntro}>
        <h2 className="text-title-s">{labels.title}</h2>
        <p className={`text-body-s ${styles.secondary}`}>{labels.body}</p>
      </div>
      <label className={styles.field}>
        <span className="text-label-m">{labels.displayName}</span>
        <input name="displayName" required maxLength={60} defaultValue="Test Admin" className={`text-body-l ${styles.input}`} />
      </label>
      <label className={styles.field}>
        <span className="text-label-m">{labels.permissions}</span>
        <textarea name="permissions" rows={3} defaultValue={menuPermissions.join(" ")} className={`text-body-m ${styles.input}`} aria-describedby="permissions-hint" />
        <span id="permissions-hint" className={`text-body-s ${styles.secondary}`}>
          {labels.permissionsHint}
        </span>
      </label>
      <div className={styles.field}>
        <span className="text-label-m">{labels.menuPermissions}</span>
        <span className={`text-body-s ${styles.secondary}`}>{menuPermissions.length === 0 ? labels.noMenuPermissions : menuPermissions.join(", ")}</span>
      </div>
      {error === null ? null : (
        <p role="alert" className={`text-body-s ${styles.error}`}>
          {error}
        </p>
      )}
      <button type="submit" disabled={pending} className={`text-label-l ${styles.submit}`}>
        {labels.submit}
      </button>
    </form>
  );
}
