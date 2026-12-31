"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useId, type ReactNode } from "react";

import type { InputError } from "./api";
import styles from "./catalogue.module.css";
import {
  CONDITIONS,
  DIMENSION_KINDS,
  DIMENSION_TESTS,
  emptyRule,
  emptyTestCase,
  ROUNDING_MODES,
  RULE_TYPES,
  TIER_MODES,
  type Condition,
  type DimensionKind,
  type DimensionTestKind,
  type PriceBookDraft,
  type RuleDraft,
  type RuleType,
  type TestCaseDraft,
} from "./price-book-model";
import { fieldErrorText } from "./ui";

/*
 * The price book editor (P0.29c): the rules typed per the contract's six rule schemas
 * (AdminPriceRuleFixedAmount for BASE and MINIMUM, PerUnit, Tiered, Adjustment for SURCHARGE and
 * DISCOUNT, Rounding, Tax) and the price test cases with their expected totals and lines (signed:
 * a DISCOUNT line is negative). It edits the model of price-book-model.ts; the workspace saves it.
 * Nothing here calculates a price, and no field has a default amount, mode or increment.
 */

type T = ReturnType<typeof createTranslator<"adminCatalogue">>;

/** The problems at one pointer (the editor's own, or the API's, whose pointers start at /content). */
export function errorsAt(errors: readonly InputError[], pointer: string): InputError[] {
  return errors.filter((error) => error.pointer === pointer || error.pointer === `/content${pointer}`);
}

function Field({
  label,
  errors,
  locale,
  children,
  hint,
}: {
  label: string;
  errors: readonly InputError[];
  locale: Locale;
  children: (props: { id: string; "aria-invalid": boolean; "aria-describedby"?: string }) => ReactNode;
  hint?: string;
}) {
  const id = useId();
  const described = errors.length > 0 || hint !== undefined ? `${id}-note` : undefined;
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      {children({ id, "aria-invalid": errors.length > 0, "aria-describedby": described })}
      {described === undefined ? null : (
        <span id={described} className={`text-body-s ${errors.length > 0 ? styles.fieldError : styles.secondary}`}>
          {errors.length > 0 ? errors.map((error) => fieldErrorText(locale, error)).join(" ") : hint}
        </span>
      )}
    </div>
  );
}

function Text({
  locale,
  label,
  value,
  onChange,
  errors,
  hint,
  inputMode,
  readOnly,
}: {
  locale: Locale;
  label: string;
  value: string;
  onChange: (value: string) => void;
  errors: readonly InputError[];
  hint?: string;
  inputMode?: "decimal" | "numeric" | "text";
  readOnly?: boolean;
}) {
  return (
    <Field label={label} errors={errors} locale={locale} hint={hint}>
      {(props) => <input {...props} className={`text-body-m ${styles.input}`} value={value} inputMode={inputMode} readOnly={readOnly} onChange={(event) => onChange(event.target.value)} />}
    </Field>
  );
}

function Choice({
  locale,
  label,
  value,
  options,
  onChange,
  errors,
}: {
  locale: Locale;
  label: string;
  value: string;
  options: readonly { value: string; label: string }[];
  onChange: (value: string) => void;
  errors: readonly InputError[];
}) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <Field label={label} errors={errors} locale={locale}>
      {(props) => (
        <select {...props} className={`text-body-m ${styles.select}`} value={value} onChange={(event) => onChange(event.target.value)}>
          {value === "" || !options.some((option) => option.value === value) ? <option value={value}>{value === "" ? t("editor.choose") : value}</option> : null}
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}

function Conditions({ t, legend, value, onChange }: { t: T; legend: string; value: readonly Condition[]; onChange: (value: Condition[]) => void }) {
  return (
    <fieldset className={styles.checkboxes}>
      <legend className="text-label-m">{legend}</legend>
      {CONDITIONS.map((condition) => (
        <label key={condition} className={`text-body-m ${styles.checkbox}`}>
          <input
            type="checkbox"
            checked={value.includes(condition)}
            onChange={(event) => onChange(event.target.checked ? [...value, condition] : value.filter((item) => item !== condition))}
          />
          {t("condition.label", { condition })}
        </label>
      ))}
    </fieldset>
  );
}

function replace<V>(items: readonly V[], index: number, value: V): V[] {
  return items.map((item, position) => (position === index ? value : item));
}

function remove<V>(items: readonly V[], index: number): V[] {
  return items.filter((_, position) => position !== index);
}

function RuleEditor({
  locale,
  rule,
  index,
  dimensions,
  errors,
  onChange,
  onRemove,
  onMove,
  count,
}: {
  locale: Locale;
  rule: RuleDraft;
  index: number;
  dimensions: readonly string[];
  errors: readonly InputError[];
  onChange: (rule: RuleDraft) => void;
  onRemove: () => void;
  onMove: (offset: number) => void;
  count: number;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const at = (field: string) => errorsAt(errors, `/rules/${index}/${field}`);
  const set = (patch: Partial<RuleDraft>) => onChange({ ...rule, ...patch });
  const modes = ROUNDING_MODES.map((mode) => ({ value: mode, label: t("roundingMode.label", { mode }) }));
  const dimensionOptions = dimensions.map((key) => ({ value: key, label: key }));
  const hasWhen = rule.type !== "ROUNDING" && rule.type !== "TAX";
  const labelErrors = errors.filter((error) => error.pointer.replace(/^\/content/, "").startsWith(`/rules/${index}/labels`));
  return (
    <div className={styles.block} data-rule-type={rule.type}>
      <div className={styles.blockHead}>
        <h4 className="text-label-l">{t("editor.ruleHeading", { position: index + 1, type: rule.type })}</h4>
        <div className={styles.buttonRow}>
          <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} disabled={index === 0} onClick={() => onMove(-1)}>
            {t("editor.moveUp")}
          </button>
          <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} disabled={index === count - 1} onClick={() => onMove(1)}>
            {t("editor.moveDown")}
          </button>
          <button type="button" className={`text-label-m ${styles.buttonDanger} ${styles.small}`} onClick={onRemove}>
            {t("editor.removeRule")}
          </button>
        </div>
      </div>
      <div className={styles.fieldGrid}>
        <Choice
          locale={locale}
          label={t("editor.ruleType")}
          value={rule.type}
          options={RULE_TYPES.map((type) => ({ value: type, label: t("ruleType.label", { type }) }))}
          onChange={(type) => onChange({ ...emptyRule(type as RuleType), code: rule.code, labels: rule.labels })}
          errors={[]}
        />
        <Text locale={locale} label={t("editor.ruleCode")} value={rule.code} onChange={(code) => set({ code })} errors={at("code")} hint={t("editor.codeHint")} />
      </div>
      <div className={styles.subRows}>
        {rule.labels.map((label, labelIndex) => (
          <div key={labelIndex} className={styles.subRow}>
            <Text
              locale={locale}
              label={t("editor.labelLanguage")}
              value={label.language}
              onChange={(language) => set({ labels: replace(rule.labels, labelIndex, { ...label, language }) })}
              errors={errorsAt(errors, `/rules/${index}/labels/${labelIndex}/language`)}
            />
            <Text
              locale={locale}
              label={t("editor.labelText")}
              value={label.text}
              onChange={(text) => set({ labels: replace(rule.labels, labelIndex, { ...label, text }) })}
              errors={errorsAt(errors, `/rules/${index}/labels/${label.language}`)}
            />
            {labelIndex === 0 ? null : (
              <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} onClick={() => set({ labels: remove(rule.labels, labelIndex) })}>
                {t("editor.remove")}
              </button>
            )}
          </div>
        ))}
        {labelErrors.some((error) => error.code === "english_label_required") ? (
          <span className={`text-body-s ${styles.fieldError}`}>{fieldErrorText(locale, { pointer: "", code: "english_label_required" })}</span>
        ) : null}
        <div>
          <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={() => set({ labels: [...rule.labels, { language: "", text: "" }] })}>
            {t("editor.addLabel")}
          </button>
        </div>
      </div>
      <div className={styles.fieldGrid}>
        {rule.type === "BASE" || rule.type === "MINIMUM" ? (
          <Text locale={locale} label={t("editor.amount")} value={rule.amount} onChange={(amount) => set({ amount })} errors={at("amount")} inputMode="decimal" />
        ) : null}
        {rule.type === "PER_UNIT" || rule.type === "TIERED" ? (
          <Choice locale={locale} label={t("editor.dimension")} value={rule.dimension} options={dimensionOptions} onChange={(dimension) => set({ dimension })} errors={at("dimension")} />
        ) : null}
        {rule.type === "PER_UNIT" ? (
          <Text locale={locale} label={t("editor.ratePerUnit")} value={rule.rate} onChange={(rate) => set({ rate })} errors={at("rate")} inputMode="decimal" />
        ) : null}
        {rule.type === "TIERED" ? (
          <Choice
            locale={locale}
            label={t("editor.tierMode")}
            value={rule.tierMode}
            options={TIER_MODES.map((mode) => ({ value: mode, label: t("tierMode.label", { mode }) }))}
            onChange={(tierMode) => set({ tierMode })}
            errors={at("mode")}
          />
        ) : null}
        {rule.type === "SURCHARGE" || rule.type === "DISCOUNT" ? (
          <>
            <Choice
              locale={locale}
              label={t("editor.adjustBy")}
              value={rule.adjustBy}
              options={[
                { value: "percent", label: t("editor.adjustByPercent") },
                { value: "amount", label: t("editor.adjustByAmount") },
              ]}
              onChange={(adjustBy) => set({ adjustBy: adjustBy as RuleDraft["adjustBy"] })}
              errors={[]}
            />
            {rule.adjustBy === "percent" ? (
              <Text locale={locale} label={t("editor.percent")} value={rule.percent} onChange={(percent) => set({ percent })} errors={at("percent")} inputMode="decimal" />
            ) : (
              <Text locale={locale} label={t("editor.amount")} value={rule.amount} onChange={(amount) => set({ amount })} errors={at("amount")} inputMode="decimal" />
            )}
          </>
        ) : null}
        {rule.type === "ROUNDING" ? (
          <>
            <Text locale={locale} label={t("editor.increment")} value={rule.increment} onChange={(increment) => set({ increment })} errors={at("increment")} inputMode="decimal" />
            <Choice locale={locale} label={t("editor.totalMode")} value={rule.mode} options={modes} onChange={(mode) => set({ mode })} errors={at("mode")} />
            <Choice locale={locale} label={t("editor.lineMode")} value={rule.lineMode} options={modes} onChange={(lineMode) => set({ lineMode })} errors={at("lineMode")} />
          </>
        ) : null}
        {rule.type === "TAX" ? (
          <>
            <Text locale={locale} label={t("editor.taxRate")} value={rule.rate} onChange={(rate) => set({ rate })} errors={at("rate")} inputMode="decimal" />
            <Choice
              locale={locale}
              label={t("editor.inclusive")}
              value={rule.inclusive}
              options={[
                { value: "false", label: t("editor.taxAdded") },
                { value: "true", label: t("editor.taxIncluded") },
              ]}
              onChange={(value) => set({ inclusive: value === "true" ? "true" : value === "false" ? "false" : "" })}
              errors={at("inclusive")}
            />
            <Choice locale={locale} label={t("editor.taxMode")} value={rule.mode} options={modes} onChange={(mode) => set({ mode })} errors={at("mode")} />
          </>
        ) : null}
      </div>
      {rule.type === "TIERED" ? (
        <div className={styles.subRows}>
          {rule.tiers.map((tier, tierIndex) => (
            <div key={tierIndex} className={styles.subRow}>
              <Text
                locale={locale}
                label={t("editor.tierUpTo")}
                value={tier.upTo}
                onChange={(upTo) => set({ tiers: replace(rule.tiers, tierIndex, { ...tier, upTo }) })}
                errors={errorsAt(errors, `/rules/${index}/tiers/${tierIndex}/upTo`)}
                hint={tierIndex === rule.tiers.length - 1 ? t("editor.tierLastHint") : undefined}
                inputMode="numeric"
              />
              <Text
                locale={locale}
                label={t("editor.tierAmount")}
                value={tier.amount}
                onChange={(amount) => set({ tiers: replace(rule.tiers, tierIndex, { ...tier, amount }) })}
                errors={errorsAt(errors, `/rules/${index}/tiers/${tierIndex}/amount`)}
                inputMode="decimal"
              />
              <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} onClick={() => set({ tiers: remove(rule.tiers, tierIndex) })}>
                {t("editor.remove")}
              </button>
            </div>
          ))}
          <div>
            <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={() => set({ tiers: [...rule.tiers, { upTo: "", amount: "" }] })}>
              {t("editor.addTier")}
            </button>
          </div>
        </div>
      ) : null}
      {hasWhen ? (
        <details className={styles.details} open={rule.whenVariants !== "" || rule.whenConditions.length > 0 || rule.whenTests.length > 0}>
          <summary className="text-label-m">{t("editor.when")}</summary>
          <div className={styles.subRows}>
            <Text
              locale={locale}
              label={t("editor.whenVariants")}
              value={rule.whenVariants}
              onChange={(whenVariants) => set({ whenVariants })}
              errors={errors.filter((error) => error.pointer.replace(/^\/content/, "").startsWith(`/rules/${index}/when/variants`))}
              hint={t("editor.listHint")}
            />
            <Conditions t={t} legend={t("editor.whenConditions")} value={rule.whenConditions} onChange={(whenConditions) => set({ whenConditions })} />
            {rule.whenTests.map((test, testIndex) => (
              <div key={testIndex} className={styles.subRow}>
                <Choice
                  locale={locale}
                  label={t("editor.dimension")}
                  value={test.dimension}
                  options={dimensionOptions}
                  onChange={(dimension) => set({ whenTests: replace(rule.whenTests, testIndex, { ...test, dimension }) })}
                  errors={errorsAt(errors, `/rules/${index}/when/dimensions/${testIndex}/dimension`)}
                />
                <Choice
                  locale={locale}
                  label={t("editor.test")}
                  value={test.test}
                  options={DIMENSION_TESTS.map((kind) => ({ value: kind, label: t("dimensionTest.label", { test: kind }) }))}
                  onChange={(kind) => set({ whenTests: replace(rule.whenTests, testIndex, { ...test, test: kind as DimensionTestKind }) })}
                  errors={[]}
                />
                <Text
                  locale={locale}
                  label={test.test === "between" ? t("editor.lower") : t("editor.value")}
                  value={test.value}
                  onChange={(value) => set({ whenTests: replace(rule.whenTests, testIndex, { ...test, value }) })}
                  errors={errors.filter((error) => {
                    const pointer = error.pointer.replace(/^\/content/, "");
                    return pointer.startsWith(`/rules/${index}/when/dimensions/${testIndex}/`) && !pointer.endsWith("/dimension") && !pointer.endsWith("/atMost");
                  })}
                />
                {test.test === "between" ? (
                  <Text
                    locale={locale}
                    label={t("editor.upper")}
                    value={test.upper}
                    onChange={(upper) => set({ whenTests: replace(rule.whenTests, testIndex, { ...test, upper }) })}
                    errors={errorsAt(errors, `/rules/${index}/when/dimensions/${testIndex}/atMost`)}
                  />
                ) : null}
                <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} onClick={() => set({ whenTests: remove(rule.whenTests, testIndex) })}>
                  {t("editor.remove")}
                </button>
              </div>
            ))}
            <div>
              <button
                type="button"
                className={`text-label-m ${styles.linkButton}`}
                onClick={() => set({ whenTests: [...rule.whenTests, { dimension: dimensions[0] ?? "", test: "equals", value: "", upper: "" }] })}
              >
                {t("editor.addTest")}
              </button>
            </div>
          </div>
        </details>
      ) : null}
    </div>
  );
}

function TestCaseEditor({
  locale,
  testCase,
  index,
  draft,
  errors,
  onChange,
  onRemove,
}: {
  locale: Locale;
  testCase: TestCaseDraft;
  index: number;
  draft: PriceBookDraft;
  errors: readonly InputError[];
  onChange: (testCase: TestCaseDraft) => void;
  onRemove: () => void;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const at = (field: string) => errorsAt(errors, `/testCases/${index}/${field}`);
  const set = (patch: Partial<TestCaseDraft>) => onChange({ ...testCase, ...patch });
  const variants = draft.variants
    .split(",")
    .map((code) => code.trim())
    .filter((code) => code.length > 0);
  const kinds = new Map(draft.dimensions.map((dimension) => [dimension.key, dimension.kind]));
  const ruleOptions = draft.rules.filter((rule) => rule.code.trim().length > 0).map((rule) => ({ value: rule.code.trim(), label: rule.code.trim() }));
  return (
    <div className={styles.block}>
      <div className={styles.blockHead}>
        <h4 className="text-label-l">{testCase.name.trim() || t("editor.testCaseHeading", { position: index + 1 })}</h4>
        <button type="button" className={`text-label-m ${styles.buttonDanger} ${styles.small}`} onClick={onRemove}>
          {t("editor.removeTestCase")}
        </button>
      </div>
      <div className={styles.fieldGrid}>
        <Text locale={locale} label={t("editor.testCaseName")} value={testCase.name} onChange={(name) => set({ name })} errors={at("name")} hint={t("editor.codeHint")} />
        <Choice
          locale={locale}
          label={t("editor.variant")}
          value={testCase.variant}
          options={variants.map((code) => ({ value: code, label: code }))}
          onChange={(variant) => set({ variant })}
          errors={at("input/variant")}
        />
        <Text
          locale={locale}
          label={t("editor.expectedTotal", { currency: draft.currency })}
          value={testCase.expectedTotal}
          onChange={(expectedTotal) => set({ expectedTotal })}
          errors={at("expected/total")}
          inputMode="decimal"
        />
      </div>
      <div className={styles.subRows}>
        <p className="text-label-m">{t("editor.inputDimensions")}</p>
        {testCase.dimensions.map((entry, entryIndex) => {
          const kind: DimensionKind | undefined = kinds.get(entry.key);
          return (
            <div key={entryIndex} className={styles.subRow}>
              <Choice
                locale={locale}
                label={t("editor.dimension")}
                value={entry.key}
                options={draft.dimensions.map((dimension) => ({ value: dimension.key, label: dimension.key }))}
                onChange={(key) => set({ dimensions: replace(testCase.dimensions, entryIndex, { ...entry, key }) })}
                errors={errorsAt(errors, `/testCases/${index}/input/dimensions/${entryIndex}`)}
              />
              {kind === "FLAG" ? (
                <Choice
                  locale={locale}
                  label={t("editor.value")}
                  value={entry.value}
                  options={[
                    { value: "true", label: t("editor.flagTrue") },
                    { value: "false", label: t("editor.flagFalse") },
                  ]}
                  onChange={(value) => set({ dimensions: replace(testCase.dimensions, entryIndex, { ...entry, value }) })}
                  errors={errorsAt(errors, `/testCases/${index}/input/dimensions/${entry.key}`)}
                />
              ) : (
                <Text
                  locale={locale}
                  label={t("editor.value")}
                  value={entry.value}
                  onChange={(value) => set({ dimensions: replace(testCase.dimensions, entryIndex, { ...entry, value }) })}
                  errors={errorsAt(errors, `/testCases/${index}/input/dimensions/${entry.key}`)}
                  hint={kind === "CODES" ? t("editor.listHint") : kind === undefined ? undefined : t("dimensionKind.label", { kind })}
                  inputMode={kind === "COUNT" ? "numeric" : "text"}
                />
              )}
              <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} onClick={() => set({ dimensions: remove(testCase.dimensions, entryIndex) })}>
                {t("editor.remove")}
              </button>
            </div>
          );
        })}
        <div>
          <button
            type="button"
            className={`text-label-m ${styles.linkButton}`}
            onClick={() => {
              const unused = draft.dimensions.find((dimension) => !testCase.dimensions.some((entry) => entry.key === dimension.key));
              set({ dimensions: [...testCase.dimensions, { key: unused?.key ?? "", value: "" }] });
            }}
          >
            {t("editor.addInputValue")}
          </button>
        </div>
        <Conditions t={t} legend={t("editor.inputConditions")} value={testCase.conditions} onChange={(conditions) => set({ conditions })} />
      </div>
      <div className={styles.subRows}>
        <p className="text-label-m">{t("editor.expectedLines")}</p>
        <p className={`text-body-s ${styles.secondary}`}>{t("editor.expectedLinesHint")}</p>
        {testCase.expectedLines.map((line, lineIndex) => (
          <div key={lineIndex} className={styles.subRow}>
            <Choice
              locale={locale}
              label={t("editor.lineRule")}
              value={line.rule}
              options={ruleOptions}
              onChange={(rule) => set({ expectedLines: replace(testCase.expectedLines, lineIndex, { ...line, rule }) })}
              errors={errorsAt(errors, `/testCases/${index}/expected/lines/${lineIndex}/rule`)}
            />
            <Text
              locale={locale}
              label={t("editor.lineAmount", { currency: draft.currency })}
              value={line.amount}
              onChange={(amount) => set({ expectedLines: replace(testCase.expectedLines, lineIndex, { ...line, amount }) })}
              errors={errorsAt(errors, `/testCases/${index}/expected/lines/${lineIndex}/amount`)}
              hint={t("editor.signedHint")}
              inputMode="decimal"
            />
            <button
              type="button"
              className={`text-label-m ${styles.buttonSecondary} ${styles.small}`}
              onClick={() => set({ expectedLines: remove(testCase.expectedLines, lineIndex) })}
            >
              {t("editor.remove")}
            </button>
          </div>
        ))}
        <div>
          <button
            type="button"
            className={`text-label-m ${styles.linkButton}`}
            onClick={() => set({ expectedLines: [...testCase.expectedLines, { rule: ruleOptions[0]?.value ?? "", amount: "" }] })}
          >
            {t("editor.addLine")}
          </button>
        </div>
      </div>
    </div>
  );
}

/**
 * The whole content editor: variants and dimensions, rules (in evaluation order), test cases.
 * Controlled: the workspace holds the model and the problems to show.
 */
export function PriceBookEditor({
  locale,
  draft,
  errors,
  onChange,
  serviceVariants,
}: {
  locale: Locale;
  draft: PriceBookDraft;
  errors: readonly InputError[];
  onChange: (draft: PriceBookDraft) => void;
  /** The service's active variant codes, offered as a hint. */
  serviceVariants: readonly string[];
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const set = (patch: Partial<PriceBookDraft>) => onChange({ ...draft, ...patch });
  const dimensionKeys = draft.dimensions.map((dimension) => dimension.key.trim()).filter((key) => key.length > 0);
  return (
    <div className={styles.main}>
      <section className={styles.main} aria-labelledby="editor-book">
        <h3 id="editor-book" className={`text-title-s ${styles.sectionTitle}`}>
          {t("editor.book")}
        </h3>
        <div className={styles.block}>
          <div className={styles.fieldGrid}>
            <Text locale={locale} label={t("editor.currency")} value={draft.currency} onChange={() => undefined} readOnly errors={errorsAt(errors, "/currency")} hint={t("editor.currencyHint")} />
            <Text
              locale={locale}
              label={t("editor.variants")}
              value={draft.variants}
              onChange={(variants) => set({ variants })}
              errors={errors.filter((error) => error.pointer.replace(/^\/content/, "").startsWith("/variants"))}
              hint={t("editor.variantsHint", { variants: serviceVariants.join(", ") })}
            />
          </div>
          <div className={styles.subRows}>
            <p className="text-label-m">{t("editor.dimensions")}</p>
            <p className={`text-body-s ${styles.secondary}`}>{t("editor.dimensionsHint")}</p>
            {draft.dimensions.map((dimension, index) => (
              <div key={index} className={styles.subRow}>
                <Text
                  locale={locale}
                  label={t("editor.dimensionKey")}
                  value={dimension.key}
                  onChange={(key) => set({ dimensions: replace(draft.dimensions, index, { ...dimension, key }) })}
                  errors={[...errorsAt(errors, `/dimensions/${index}`), ...errorsAt(errors, `/dimensions/${dimension.key}`)]}
                />
                <Choice
                  locale={locale}
                  label={t("editor.dimensionKind")}
                  value={dimension.kind}
                  options={DIMENSION_KINDS.map((kind) => ({ value: kind, label: t("dimensionKind.label", { kind }) }))}
                  onChange={(kind) => set({ dimensions: replace(draft.dimensions, index, { ...dimension, kind: kind as DimensionKind }) })}
                  errors={[]}
                />
                <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} onClick={() => set({ dimensions: remove(draft.dimensions, index) })}>
                  {t("editor.remove")}
                </button>
              </div>
            ))}
            <div>
              <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={() => set({ dimensions: [...draft.dimensions, { key: "", kind: "COUNT" }] })}>
                {t("editor.addDimension")}
              </button>
            </div>
          </div>
        </div>
      </section>

      <section className={styles.main} aria-labelledby="editor-rules">
        <h3 id="editor-rules" className={`text-title-s ${styles.sectionTitle}`}>
          {t("editor.rules")}
        </h3>
        <p className={`text-body-s ${styles.secondary}`}>{t("editor.rulesHint")}</p>
        {draft.rules.map((rule, index) => (
          <RuleEditor
            key={index}
            locale={locale}
            rule={rule}
            index={index}
            count={draft.rules.length}
            dimensions={dimensionKeys}
            errors={errors}
            onChange={(next) => set({ rules: replace(draft.rules, index, next) })}
            onRemove={() => set({ rules: remove(draft.rules, index) })}
            onMove={(offset) => {
              const target = index + offset;
              if (target < 0 || target >= draft.rules.length) return;
              const rules = [...draft.rules];
              [rules[index], rules[target]] = [rules[target] as RuleDraft, rules[index] as RuleDraft];
              set({ rules });
            }}
          />
        ))}
        <AddRule t={t} onAdd={(type) => set({ rules: [...draft.rules, emptyRule(type)] })} />
      </section>

      <section className={styles.main} aria-labelledby="editor-cases">
        <h3 id="editor-cases" className={`text-title-s ${styles.sectionTitle}`}>
          {t("editor.testCases")}
        </h3>
        {draft.testCases.map((testCase, index) => (
          <TestCaseEditor
            key={index}
            locale={locale}
            testCase={testCase}
            index={index}
            draft={draft}
            errors={errors}
            onChange={(next) => set({ testCases: replace(draft.testCases, index, next) })}
            onRemove={() => set({ testCases: remove(draft.testCases, index) })}
          />
        ))}
        <div>
          <button
            type="button"
            className={`text-label-m ${styles.buttonSecondary} ${styles.small}`}
            onClick={() => set({ testCases: [...draft.testCases, emptyTestCase(draft.variants.split(",")[0]?.trim() ?? "")] })}
          >
            {t("editor.addTestCase")}
          </button>
        </div>
      </section>
    </div>
  );
}

function AddRule({ t, onAdd }: { t: T; onAdd: (type: RuleType) => void }) {
  const id = useId();
  return (
    <div className={styles.subRow}>
      <div className={styles.field}>
        <label htmlFor={id} className="text-label-m">
          {t("editor.addRule")}
        </label>
        <select
          id={id}
          className={`text-body-m ${styles.select}`}
          value=""
          onChange={(event) => {
            if (event.target.value !== "") onAdd(event.target.value as RuleType);
          }}
        >
          <option value="">{t("editor.choose")}</option>
          {RULE_TYPES.map((type) => (
            <option key={type} value={type}>
              {t("ruleType.label", { type })}
            </option>
          ))}
        </select>
      </div>
    </div>
  );
}
