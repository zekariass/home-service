#!/usr/bin/env node
// Checks the message catalogue of packages/i18n. Exits 1 on any error.
//
//   node scripts/check-messages.mjs                       check the catalogue
//   node scripts/check-messages.mjs --needs-review        also list every message awaiting review
//   node scripts/check-messages.mjs --generate            rewrite src/generated from the files
//   node scripts/check-messages.mjs --mark-reviewed am/common welcome visitCount
//                                                         record that a native speaker checked
//                                                         these keys (moves them to reviewed/)
//
// The catalogue is one flat JSON object per language and namespace: <lang>/<namespace>.json.
// English (en) is the reference. For every other language the check fails when:
//   - a namespace file or a key that English has is missing, or a key English lacks is present;
//   - a message is not a string or is not valid ICU MessageFormat (plurals need `other`);
//   - a message's ICU arguments differ from the English message's (a dropped {count});
//   - a plural uses a category the language does not have (for example `few` in Amharic);
//   - a message has no review status (below), or a file under src/generated is out of date.
//
// Review status (AGENTS.md §7, task H.10). Every non-English message must be in exactly one of:
//   needs-review/<lang>/<namespace>.json  an array of keys: written by AI, not yet checked
//   reviewed/<lang>/<namespace>.json      { key: fingerprint }: checked by a native speaker
// The fingerprint is a hash of the message as reviewed, so editing a reviewed message fails
// the check until it is moved back to needs-review or reviewed again. A message in neither
// list fails, so an unmarked AI translation can never pass as reviewed.
import { readdirSync, readFileSync, existsSync, writeFileSync, rmSync, mkdirSync } from 'node:fs';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

import { parse, TYPE } from '@formatjs/icu-messageformat-parser';

import {
  GENERATED_DIR,
  LOCALES,
  NAMESPACE_NAME,
  NEEDS_REVIEW_DIR,
  REFERENCE_LOCALE,
  REVIEWED_DIR,
  fingerprint,
  generatedFilesIn,
  generatedFor,
  namespacesIn,
} from './catalog.mjs';

export { LOCALES, REFERENCE_LOCALE, NEEDS_REVIEW_DIR, REVIEWED_DIR, fingerprint };

function readJson(root, file, errors) {
  try {
    return JSON.parse(readFileSync(join(root, file), 'utf8'));
  } catch (error) {
    errors.push(`${file}: not valid JSON (${error.message})`);
    return undefined;
  }
}

function isPlainObject(value) {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Collects the argument names a parsed ICU message uses, and checks its plural categories. */
function walk(elements, locale, where, args, errors) {
  for (const element of elements) {
    switch (element.type) {
      case TYPE.argument:
      case TYPE.number:
      case TYPE.date:
      case TYPE.time:
        args.add(element.value);
        break;
      case TYPE.select:
        args.add(element.value);
        for (const option of Object.values(element.options)) {
          walk(option.value, locale, where, args, errors);
        }
        break;
      case TYPE.plural: {
        args.add(element.value);
        const type = element.pluralType === 'ordinal' ? 'ordinal' : 'cardinal';
        const categories = new Intl.PluralRules(locale, { type }).resolvedOptions().pluralCategories;
        for (const [selector, option] of Object.entries(element.options)) {
          if (!selector.startsWith('=') && !categories.includes(selector)) {
            errors.push(
              `${where}: plural category "${selector}" does not exist in "${locale}" ` +
                `(it has ${categories.join(', ')})`,
            );
          }
          walk(option.value, locale, where, args, errors);
        }
        break;
      }
      case TYPE.tag:
        walk(element.children, locale, where, args, errors);
        break;
      default:
        break;
    }
  }
}

/** Parses one message and returns its argument names, or undefined if it is invalid. */
function argumentsOf(message, locale, where, errors) {
  if (typeof message !== 'string') {
    errors.push(`${where}: the message must be a string`);
    return undefined;
  }
  let ast;
  try {
    // Same parser options as the runtime (src/index.ts): tags are literal text.
    ast = parse(message, { ignoreTag: true, requiresOtherClause: true });
  } catch (error) {
    errors.push(`${where}: invalid ICU message (${error.message})`);
    return undefined;
  }
  const args = new Set();
  walk(ast, locale, where, args, errors);
  return args;
}

function sameSet(a, b) {
  return a.size === b.size && [...a].every((item) => b.has(item));
}

/**
 * Checks the catalogue under `root` (the packages/i18n folder) for `locales`, English first.
 * Returns the errors found and the keys awaiting review, by locale and namespace.
 */
export function checkMessages(root, locales = LOCALES) {
  const errors = [];
  const needsReview = [];

  const referenceNamespaces = namespacesIn(join(root, REFERENCE_LOCALE));
  const catalogue = {};
  for (const locale of locales) {
    catalogue[locale] = {};
    for (const namespace of namespacesIn(join(root, locale))) {
      const file = `${locale}/${namespace}.json`;
      const content = readJson(root, file, errors);
      if (content === undefined) {
        continue;
      }
      if (!isPlainObject(content)) {
        errors.push(`${file}: must be one flat object of key to message`);
        continue;
      }
      catalogue[locale][namespace] = content;
    }
  }

  for (const namespace of referenceNamespaces) {
    const reference = catalogue[REFERENCE_LOCALE][namespace];
    if (reference === undefined) {
      continue;
    }
    const referenceArgs = {};
    for (const [key, message] of Object.entries(reference)) {
      referenceArgs[key] = argumentsOf(message, REFERENCE_LOCALE, `en/${namespace}.json "${key}"`, errors);
    }

    for (const locale of locales.filter((l) => l !== REFERENCE_LOCALE)) {
      const file = `${locale}/${namespace}.json`;
      const messages = catalogue[locale][namespace];
      if (messages === undefined) {
        if (!existsSync(join(root, file))) {
          errors.push(`${file}: missing; en/${namespace}.json has it`);
        }
        continue;
      }
      for (const key of Object.keys(reference)) {
        if (!Object.hasOwn(messages, key)) {
          errors.push(`${file}: missing key "${key}" that en/${namespace}.json has`);
        }
      }
      for (const [key, message] of Object.entries(messages)) {
        if (!Object.hasOwn(reference, key)) {
          errors.push(`${file}: key "${key}" is not in en/${namespace}.json; remove it or add it there`);
          continue;
        }
        const args = argumentsOf(message, locale, `${file} "${key}"`, errors);
        const expected = referenceArgs[key];
        if (args !== undefined && expected !== undefined && !sameSet(args, expected)) {
          errors.push(
            `${file} "${key}": uses arguments {${[...args].sort().join(', ')}} ` +
              `but English uses {${[...expected].sort().join(', ')}}`,
          );
        }
      }
    }
  }

  for (const locale of locales) {
    for (const namespace of namespacesIn(join(root, locale))) {
      if (!referenceNamespaces.includes(namespace)) {
        errors.push(`${locale}/${namespace}.json: en/${namespace}.json does not exist`);
      }
    }
  }

  checkReviewStatus(root, locales, catalogue, errors, needsReview);

  for (const namespace of referenceNamespaces) {
    if (!NAMESPACE_NAME.test(namespace)) {
      errors.push(`en/${namespace}.json: namespace names are lower camelCase, for example "serviceForms"`);
    }
  }
  const expected = generatedFor(root, locales);
  const stale = [...new Set([...Object.keys(expected), ...generatedFilesIn(root)])]
    .sort()
    .filter((file) => {
      const path = join(root, file);
      const current = existsSync(path) ? readFileSync(path, 'utf8').replaceAll('\r\n', '\n') : undefined;
      return current !== expected[file];
    });
  if (stale.length > 0) {
    errors.push(`${GENERATED_DIR}: out of date with the message files (${stale.join(', ')}); run npm run i18n:generate`);
  }

  return { errors, needsReview, locales };
}

/** Reads one review file: the needs-review array, or the reviewed { key: fingerprint } object. */
function readReviewFile(root, file, kind, errors) {
  if (!existsSync(join(root, file))) {
    return undefined;
  }
  const content = readJson(root, file, errors);
  if (content === undefined) {
    return undefined;
  }
  if (kind === NEEDS_REVIEW_DIR) {
    if (!Array.isArray(content) || !content.every((key) => typeof key === 'string')) {
      errors.push(`${file}: must be an array of message keys`);
      return undefined;
    }
    return new Map(content.map((key) => [key, undefined]));
  }
  if (!isPlainObject(content) || !Object.values(content).every((value) => typeof value === 'string')) {
    errors.push(`${file}: must be an object of message key to fingerprint`);
    return undefined;
  }
  return new Map(Object.entries(content));
}

function checkReviewStatus(root, locales, catalogue, errors, needsReview) {
  const translated = locales.filter((locale) => locale !== REFERENCE_LOCALE);

  // Review files for a language or namespace that does not exist.
  for (const kind of [NEEDS_REVIEW_DIR, REVIEWED_DIR]) {
    if (!existsSync(join(root, kind))) {
      continue;
    }
    for (const locale of readdirSync(join(root, kind))) {
      if (!translated.includes(locale)) {
        errors.push(`${kind}/${locale}: not a translated language (${translated.join(', ')})`);
        continue;
      }
      for (const namespace of namespacesIn(join(root, kind, locale))) {
        if (catalogue[locale]?.[namespace] === undefined && !existsSync(join(root, locale, `${namespace}.json`))) {
          errors.push(`${kind}/${locale}/${namespace}.json: ${locale}/${namespace}.json does not exist`);
        }
      }
    }
  }

  for (const locale of translated) {
    for (const [namespace, messages] of Object.entries(catalogue[locale])) {
      const pendingFile = `${NEEDS_REVIEW_DIR}/${locale}/${namespace}.json`;
      const reviewedFile = `${REVIEWED_DIR}/${locale}/${namespace}.json`;
      const pending = readReviewFile(root, pendingFile, NEEDS_REVIEW_DIR, errors) ?? new Map();
      const reviewed = readReviewFile(root, reviewedFile, REVIEWED_DIR, errors) ?? new Map();
      const file = `${locale}/${namespace}.json`;

      for (const [key, message] of Object.entries(messages)) {
        const isPending = pending.has(key);
        const isReviewed = reviewed.has(key);
        if (isPending && isReviewed) {
          errors.push(`${file} "${key}": listed in both ${pendingFile} and ${reviewedFile}; keep one`);
        } else if (isPending) {
          needsReview.push({ locale, namespace, key, message });
        } else if (isReviewed) {
          if (typeof message === 'string' && reviewed.get(key) !== fingerprint(message)) {
            errors.push(
              `${file} "${key}": changed since a native speaker reviewed it; add it back to ` +
                `${pendingFile} and remove it from ${reviewedFile}, or review it again ` +
                `(npm run i18n:mark-reviewed -- ${locale}/${namespace} ${key})`,
            );
          }
        } else {
          errors.push(
            `${file} "${key}": no review status; add it to ${pendingFile} if AI wrote it, ` +
              `or record a native speaker's review (npm run i18n:mark-reviewed -- ${locale}/${namespace} ${key})`,
          );
        }
      }
      for (const [list, listFile] of [
        [pending, pendingFile],
        [reviewed, reviewedFile],
      ]) {
        for (const key of list.keys()) {
          if (!Object.hasOwn(messages, key)) {
            errors.push(`${listFile}: key "${key}" is not in ${file}`);
          }
        }
      }
    }
  }
}

function writeJson(path, value) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, `${JSON.stringify(value, null, 2)}\n`);
}

/**
 * Records that a native speaker checked `keys` of `<locale>/<namespace>`: moves them from
 * needs-review to reviewed, with the fingerprint of the message as it is now.
 */
export function markReviewed(root, target, keys) {
  const [locale, namespace] = target.split('/');
  if (!locale || !namespace || locale === REFERENCE_LOCALE || keys.length === 0) {
    throw new Error('usage: --mark-reviewed <lang>/<namespace> <key>...  (for example am/common welcome)');
  }
  const messages = JSON.parse(readFileSync(join(root, locale, `${namespace}.json`), 'utf8'));
  const pendingPath = join(root, NEEDS_REVIEW_DIR, locale, `${namespace}.json`);
  const reviewedPath = join(root, REVIEWED_DIR, locale, `${namespace}.json`);
  const pending = existsSync(pendingPath) ? JSON.parse(readFileSync(pendingPath, 'utf8')) : [];
  const reviewed = existsSync(reviewedPath) ? JSON.parse(readFileSync(reviewedPath, 'utf8')) : {};
  for (const key of keys) {
    if (typeof messages[key] !== 'string') {
      throw new Error(`${locale}/${namespace}.json has no message "${key}"`);
    }
    reviewed[key] = fingerprint(messages[key]);
  }
  const remaining = pending.filter((key) => !keys.includes(key));
  if (remaining.length > 0) {
    writeJson(pendingPath, remaining);
  } else {
    rmSync(pendingPath, { force: true });
  }
  writeJson(reviewedPath, Object.fromEntries(Object.entries(reviewed).sort(([a], [b]) => a.localeCompare(b))));
}

/** Rewrites src/generated from the message files, removing what is no longer generated. */
export function writeGenerated(root, locales = LOCALES) {
  rmSync(join(root, GENERATED_DIR), { recursive: true, force: true });
  for (const [file, content] of Object.entries(generatedFor(root, locales))) {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), content);
  }
}

function main(argv) {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
  if (argv[0] === '--generate') {
    writeGenerated(root);
    console.log(`Wrote ${GENERATED_DIR}.`);
    return 0;
  }
  if (argv[0] === '--mark-reviewed') {
    markReviewed(root, argv[1] ?? '', argv.slice(2));
    console.log(`Marked ${argv.slice(2).join(', ')} in ${argv[1]} as reviewed.`);
    return 0;
  }
  const { errors, needsReview, locales } = checkMessages(root);
  if (argv.includes('--needs-review')) {
    for (const { locale, namespace, key, message } of needsReview) {
      console.log(`${locale}/${namespace}.json  ${key}  ${message}`);
    }
    console.log(`${needsReview.length} message(s) marked needs-review.`);
  }
  if (errors.length > 0) {
    for (const error of errors) {
      console.error(`error: ${error}`);
    }
    console.error(`Message check failed with ${errors.length} error(s).`);
    return 1;
  }
  console.log(
    `Messages OK: ${locales.join(', ')}; ${needsReview.length} message(s) marked needs-review ` +
      '(list them with npm run i18n:needs-review).',
  );
  return 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  process.exitCode = main(process.argv.slice(2));
}
