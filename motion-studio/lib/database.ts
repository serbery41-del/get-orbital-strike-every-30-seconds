import { DatabaseSync } from 'node:sqlite';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
const globalDb=globalThis as typeof globalThis & {leafDb?:DatabaseSync};
export function db(){if(globalDb.leafDb)return globalDb.leafDb;const path=join(process.cwd(),'data');mkdirSync(path,{recursive:true});const database=new DatabaseSync(join(path,'studio.sqlite'));database.exec(`PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS collections (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, slug TEXT NOT NULL UNIQUE, created_at TEXT DEFAULT CURRENT_TIMESTAMP); CREATE TABLE IF NOT EXISTS variants (id INTEGER PRIMARY KEY AUTOINCREMENT, collection_id INTEGER NOT NULL REFERENCES collections(id), template_id TEXT NOT NULL, name TEXT NOT NULL, params TEXT NOT NULL, created_at TEXT DEFAULT CURRENT_TIMESTAMP); INSERT OR IGNORE INTO collections(name,slug) VALUES ('My favorites','my-favorites');`);globalDb.leafDb=database;return database;}
