// Run with: npm run scripts:test (node --test "scripts/*.test.mjs")
import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { MIGRATION_ROOT, checkMigrations, parseMigrationName, parseNameStatus } from './check-migrations.mjs';

const m = (relative) => MIGRATION_ROOT + relative;
const EXTENSIONS = m('shared/V20261223_0900__enable_extensions.sql');

describe('parseMigrationName', () => {
  test('accepts the documented example and returns a sortable version', () => {
    assert.deepEqual(parseMigrationName('V20261223_1430__assignment_holds.sql'), { version: '202612231430' });
  });

  test('accepts single-word and digit-containing descriptions', () => {
    assert.ok(parseMigrationName('V20261223_0900__init.sql').version);
    assert.ok(parseMigrationName('V20261223_0900__add_iso_4217_codes.sql').version);
  });

  for (const name of [
    'V1__init.sql',
    'V20261223__init.sql',
    'V20261223_1430_assignment_holds.sql',
    'V20261223_1430__Assignment_Holds.sql',
    'V20261223_1430__assignment-holds.sql',
    'V20261223_1430__assignment__holds.sql',
    'V20261223_1430__assignment_holds_.sql',
    'V20261223_1430__.sql',
    'V20261223_1430__assignment_holds.SQL',
    'V20261223_1430__assignment_holds.sql.bak',
    'R__refresh_views.sql',
    'v20261223_1430__assignment_holds.sql',
  ]) {
    test(`rejects ${name}`, () => {
      assert.match(parseMigrationName(name).error, /must match/);
    });
  }

  test('rejects impossible dates and times', () => {
    assert.match(parseMigrationName('V20261301_1430__x.sql').error, /not a valid date/);
    assert.match(parseMigrationName('V20260230_1430__x.sql').error, /not a valid date/);
    assert.match(parseMigrationName('V20261223_2400__x.sql').error, /not a valid time/);
    assert.match(parseMigrationName('V20261223_1460__x.sql').error, /not a valid time/);
  });
});

describe('checkMigrations', () => {
  test('passes when there are no migrations at all', () => {
    assert.deepEqual(checkMigrations({ changes: [], baseFiles: [] }), []);
  });

  test('accepts the first migration when the base has none (P0.04)', () => {
    assert.deepEqual(checkMigrations({ changes: [{ status: 'A', path: EXTENSIONS }], baseFiles: [] }), []);
  });

  test('ignores changes outside the migration folder', () => {
    const changes = [
      { status: 'M', path: 'home-service-api/pom.xml' },
      { status: 'D', path: 'home-service-api/src/main/resources/application.yaml' },
    ];
    assert.deepEqual(checkMigrations({ changes, baseFiles: [EXTENSIONS] }), []);
  });

  test('ignores dotfiles such as .gitkeep', () => {
    const changes = [
      { status: 'A', path: m('booking/.gitkeep') },
      { status: 'D', path: m('shared/.gitkeep') },
    ];
    assert.deepEqual(checkMigrations({ changes, baseFiles: [m('shared/.gitkeep')] }), []);
  });

  test('accepts a new migration later than every migration on the base, in any module', () => {
    const changes = [{ status: 'A', path: m('booking/V20261224_1000__orders.sql') }];
    assert.deepEqual(checkMigrations({ changes, baseFiles: [EXTENSIONS] }), []);
  });

  test('fails when an existing migration is modified', () => {
    const errors = checkMigrations({ changes: [{ status: 'M', path: EXTENSIONS }], baseFiles: [EXTENSIONS] });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /enable_extensions\.sql: an existing migration was modified/);
  });

  test('fails when an existing migration changes type', () => {
    const errors = checkMigrations({ changes: [{ status: 'T', path: EXTENSIONS }], baseFiles: [EXTENSIONS] });
    assert.match(errors[0], /was modified/);
  });

  test('fails when an existing migration is deleted', () => {
    const errors = checkMigrations({ changes: [{ status: 'D', path: EXTENSIONS }], baseFiles: [EXTENSIONS] });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /was deleted/);
  });

  test('fails when an existing migration is renamed, even to a valid later name', () => {
    const renamed = m('shared/V20261224_0900__enable_extensions.sql');
    const errors = checkMigrations({
      changes: [{ status: 'R100', oldPath: EXTENSIONS, path: renamed }],
      baseFiles: [EXTENSIONS],
    });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /was renamed to .*V20261224_0900__enable_extensions\.sql/);
  });

  test('fails when an existing migration is moved out of the migration folder', () => {
    const errors = checkMigrations({
      changes: [{ status: 'R090', oldPath: EXTENSIONS, path: 'home-service-api/old.sql' }],
      baseFiles: [EXTENSIONS],
    });
    assert.match(errors[0], /was renamed/);
  });

  test('checks a file moved into the migration folder like a new one', () => {
    const errors = checkMigrations({
      changes: [{ status: 'R100', oldPath: 'notes/draft.sql', path: m('booking/draft.sql') }],
      baseFiles: [],
    });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /draft\.sql: name must match/);
  });

  test('fails when a new migration is badly named', () => {
    const errors = checkMigrations({ changes: [{ status: 'A', path: m('booking/V2__orders.sql') }], baseFiles: [] });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /V2__orders\.sql: name must match V<yyyyMMdd>_<HHmm>__<snake_case_description>\.sql/);
  });

  test('fails when a new migration is not inside a module folder', () => {
    const atRoot = checkMigrations({ changes: [{ status: 'A', path: m('V20261224_1000__orders.sql') }], baseFiles: [] });
    assert.match(atRoot[0], /directly in a module folder/);
    const nested = checkMigrations({ changes: [{ status: 'A', path: m('booking/v2/V20261224_1000__orders.sql') }], baseFiles: [] });
    assert.match(nested[0], /directly in a module folder/);
  });

  test('fails when the module folder is not lower case', () => {
    const errors = checkMigrations({ changes: [{ status: 'A', path: m('Booking/V20261224_1000__orders.sql') }], baseFiles: [] });
    assert.match(errors[0], /module folder "Booking"/);
  });

  test('fails when a new migration is older than the latest one on the base', () => {
    const errors = checkMigrations({
      changes: [{ status: 'A', path: m('booking/V20261222_1000__orders.sql') }],
      baseFiles: [EXTENSIONS],
    });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /V20261222_1000 must be later than V20261223_0900 \(.*enable_extensions\.sql\)/);
  });

  test('fails when a new migration has the same version as the latest one on the base', () => {
    const errors = checkMigrations({
      changes: [{ status: 'A', path: m('booking/V20261223_0900__orders.sql') }],
      baseFiles: [EXTENSIONS],
    });
    assert.match(errors[0], /must be later than V20261223_0900/);
  });

  test('compares with the base tip, so a migration merged meanwhile on another module wins', () => {
    // The branch left main before booking's migration merged; its own migration is now older.
    const errors = checkMigrations({
      changes: [{ status: 'A', path: m('pricing/V20261224_0800__price_lists.sql') }],
      baseFiles: [EXTENSIONS, m('booking/V20261224_1200__orders.sql')],
    });
    assert.match(errors[0], /must be later than V20261224_1200 \(.*booking/);
  });

  test('fails when two new migrations share a version', () => {
    const errors = checkMigrations({
      changes: [
        { status: 'A', path: m('booking/V20261224_1000__orders.sql') },
        { status: 'A', path: m('pricing/V20261224_1000__price_lists.sql') },
      ],
      baseFiles: [EXTENSIONS],
    });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /price_lists\.sql: version V20261224_1000 is also used by .*orders\.sql/);
  });

  test('ignores badly named files that are already on the base when finding the latest version', () => {
    const errors = checkMigrations({
      changes: [{ status: 'A', path: m('booking/V20261224_1000__orders.sql') }],
      baseFiles: [m('legacy/V99999999_9999__nonsense.sql'), EXTENSIONS],
    });
    assert.deepEqual(errors, []);
  });

  test('reports every problem, not just the first', () => {
    const errors = checkMigrations({
      changes: [
        { status: 'M', path: EXTENSIONS },
        { status: 'A', path: m('booking/orders.sql') },
        { status: 'A', path: m('pricing/V20261201_1000__price_lists.sql') },
      ],
      baseFiles: [EXTENSIONS],
    });
    assert.equal(errors.length, 3);
  });
});

describe('parseNameStatus', () => {
  test('parses NUL-separated output including renames and paths with spaces', () => {
    const output = ['A', 'a b.sql', 'R100', 'old.sql', 'new.sql', 'M', 'c.sql', ''].join('\0');
    assert.deepEqual(parseNameStatus(output), [
      { status: 'A', path: 'a b.sql' },
      { status: 'R100', oldPath: 'old.sql', path: 'new.sql' },
      { status: 'M', path: 'c.sql' },
    ]);
  });

  test('returns nothing for empty output', () => {
    assert.deepEqual(parseNameStatus(''), []);
  });
});
