import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { EmptyState, ErrorState, PageHeader, SkeletonBar } from "@/components/states/States";
import { formatInstant } from "@/features/catalogue/time";
import { StatusChip } from "@/features/catalogue/ui";
import requestStyles from "@/features/requests/requests.module.css";

import type { ContactAbilities } from "./access";
import { ActionNoticeProvider, type ServerAction } from "./ActionForm";
import type { FollowUpTask } from "./api";
import styles from "./contacts.module.css";
import type { TaskParams, TasksState } from "./load";
import { TaskActions } from "./TaskActions";
import { recordHref, recordTypeLabel } from "./ui";

const ROUTE = "/follow-up-tasks";

function tabHref(overdue: boolean): string {
  return overdue ? `${ROUTE}?overdue=true` : ROUTE;
}

function nextHref(params: TaskParams, cursor: string): string {
  const query = new URLSearchParams();
  if (params.overdue) query.set("overdue", "true");
  query.set("cursor", cursor);
  return `${ROUTE}?${query.toString()}`;
}

/** The API is not configured, or no market is selected: the page cannot load anything. */
export function TasksContextProblem({ locale, kind }: { locale: Locale; kind: "unconfigured" | "noMarket" }) {
  const shell = createTranslator(locale, "adminShell");
  const t = createTranslator(locale, "adminContacts");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      {kind === "unconfigured" ? (
        <ErrorState title={shell("errors.configTitle")} body={shell("errors.configBody")} />
      ) : (
        <ErrorState title={t("context.noMarketTitle")} body={t("context.noMarketBody")} />
      )}
    </>
  );
}

/**
 * "My follow-up tasks": the signed-in staff member's OPEN tasks in the selected market, in the
 * API's order (earliest due first, so overdue ones come first), each with its record, next action
 * and due time in the market's time zone (the response's `timeZone`), and, with the permission,
 * complete and reassign. No Figma frame exists for this page: it follows the console's list,
 * card, chip and form components.
 */
export function MyTasksView({
  locale,
  marketName,
  market,
  params,
  state,
  abilities,
  actions,
}: {
  locale: Locale;
  marketName: string;
  market: string;
  params: TaskParams;
  state: TasksState;
  abilities: ContactAbilities;
  actions: { readonly complete: ServerAction; readonly reassign: ServerAction };
}) {
  const t = createTranslator(locale, "adminContacts");
  const shell = createTranslator(locale, "adminShell");
  const header = (
    <>
      <PageHeader title={t("tasks.title", { market: marketName })} subtitle={t("tasks.subtitle")} />
      <nav aria-label={t("tasks.tabsLabel")}>
        <ul className={requestStyles.tabs}>
          {[false, true].map((overdue) => {
            const active = params.overdue === overdue;
            return (
              <li key={String(overdue)}>
                <Link href={tabHref(overdue)} className={`text-label-m ${requestStyles.tab} ${active ? requestStyles.tabActive : ""}`} aria-current={active ? "page" : undefined}>
                  {t("tasks.tab", { tab: overdue ? "overdue" : "open" })}
                </Link>
              </li>
            );
          })}
        </ul>
      </nav>
    </>
  );
  if (state.kind === "failed") {
    const kind = state.status === 404 ? "notFound" : state.status === 403 ? "forbidden" : "other";
    return (
      <>
        {header}
        <ErrorState
          title={t("loadError.title", { kind })}
          body={t("loadError.body", { kind })}
          retry={kind === "other" ? { label: shell("errors.retry"), href: tabHref(params.overdue) } : undefined}
          reference={state.correlationId === null ? undefined : shell("errors.reference", { reference: state.correlationId })}
        />
      </>
    );
  }
  // Empty only when no page follows: a page can be empty while a later one is not.
  if (state.items.length === 0 && state.nextCursor === null) {
    return (
      <>
        {header}
        <EmptyState icon="chat-active" title={t("tasks.emptyTitle")} body={t("tasks.emptyBody")} action={{ label: t("tasks.refresh"), href: tabHref(params.overdue) }} />
      </>
    );
  }
  return (
    <ActionNoticeProvider locale={locale}>
      {header}
      {abilities.recordContacts ? null : <p className={`text-body-s ${requestStyles.secondary}`}>{t("tasks.readOnly")}</p>}
      {state.items.length === 0 ? (
        <p className={`text-body-m ${requestStyles.secondary}`}>{t("tasks.emptyPage")}</p>
      ) : (
        <ul className={styles.tasks} aria-label={t("tasks.caption")}>
          {state.items.map((task) => (
            <TaskCard key={task.id} locale={locale} task={task} market={market} canAct={abilities.recordContacts && task.status === "OPEN"} actions={actions} />
          ))}
        </ul>
      )}
      {state.nextCursor === null ? null : (
        <div>
          <Link href={nextHref(params, state.nextCursor)} className={`text-label-l ${requestStyles.buttonSecondary}`}>
            {t("tasks.next")}
          </Link>
        </div>
      )}
    </ActionNoticeProvider>
  );
}

function TaskCard({
  locale,
  task,
  market,
  canAct,
  actions,
}: {
  locale: Locale;
  task: FollowUpTask;
  market: string;
  canAct: boolean;
  actions: { readonly complete: ServerAction; readonly reassign: ServerAction };
}) {
  const t = createTranslator(locale, "adminContacts");
  const href = recordHref(task.record.recordType, task.record.recordId);
  return (
    <li className={`${requestStyles.card} ${task.overdue ? styles.taskOverdue : ""}`}>
      <div className={styles.taskHead}>
        <p className="text-label-l">{task.nextAction ?? <span className={requestStyles.tertiary}>{t("tasks.nextActionErased")}</span>}</p>
        {task.overdue ? <StatusChip tone="danger" icon="alert-circle" label={t("tasks.overdue")} /> : <StatusChip tone="warning" label={t("tasks.open")} />}
      </div>
      <p className="text-body-s">{t("tasks.due", { at: formatInstant(locale, task.dueAt, task.timeZone) })}</p>
      <p className={`text-body-s ${requestStyles.secondary}`}>
        {t("tasks.record", { type: recordTypeLabel(locale, task.record.recordType), id: task.record.recordId })}
        {href === null ? null : (
          <>
            {t("list.separator")}
            <Link href={href} className={requestStyles.link}>
              {t("tasks.openRecord")}
            </Link>
          </>
        )}
      </p>
      {task.createdByType === "SYSTEM" ? <p className={`text-caption ${requestStyles.secondary}`}>{t("tasks.createdBySystem")}</p> : null}
      {task.reassignedAt === undefined ? null : <p className={`text-caption ${requestStyles.secondary}`}>{t("tasks.reassigned", { at: formatInstant(locale, task.reassignedAt, task.timeZone) })}</p>}
      {canAct ? <TaskActions locale={locale} market={market} taskId={task.id} lockVersion={task.lockVersion} actions={actions} /> : null}
    </li>
  );
}

/** The page while it loads: skeleton cards (States page). */
export function TasksLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminContacts");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      <div className={styles.tasks} role="status" aria-label={t("tasks.loading")}>
        {[0, 1, 2].map((row) => (
          <div key={row} className={requestStyles.card}>
            <SkeletonBar width="50%" height="md" />
            <SkeletonBar width="30%" />
          </div>
        ))}
      </div>
    </>
  );
}
