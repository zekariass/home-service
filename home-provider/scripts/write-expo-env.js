// Writes expo-env.d.ts, which tsc needs for expo/types (CSS modules, images, assets). `expo start`
// normally writes it, and git ignores it, so `npm run typecheck` on a fresh checkout would fail
// without this step. The content is what Expo writes (@expo/cli, type-generation/expo-env.js).
const fs = require('node:fs');
const path = require('node:path');

const template = `/// <reference types="expo/types" />

// NOTE: This file should not be edited and should be in your git ignore`;

fs.writeFileSync(path.join(__dirname, '..', 'expo-env.d.ts'), template);
