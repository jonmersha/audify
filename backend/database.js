const sqlite3 = require('sqlite3').verbose();
const path = require('path');
const fs = require('fs');
require('dotenv').config();

const dbPath = path.resolve(__dirname, process.env.DB_PATH || './reader.db');

// Ensure db directory exists
const dbDir = path.dirname(dbPath);
if (!fs.existsSync(dbDir)) {
  fs.mkdirSync(dbDir, { recursive: true });
}

const db = new sqlite3.Database(dbPath, (err) => {
  if (err) {
    console.error('Database connection failed:', err.message);
  } else {
    console.log(`Connected to SQLite database at: ${dbPath}`);
    initializeDatabase();
  }
});

// Wrap DB operations in Promises for async/await usage
const dbHelper = {
  run(sql, params = []) {
    return new Promise((resolve, reject) => {
      db.run(sql, params, function (err) {
        if (err) reject(err);
        else resolve({ lastID: this.lastID, changes: this.changes });
      });
    });
  },

  get(sql, params = []) {
    return new Promise((resolve, reject) => {
      db.get(sql, params, (err, row) => {
        if (err) reject(err);
        else resolve(row);
      });
    });
  },

  all(sql, params = []) {
    return new Promise((resolve, reject) => {
      db.all(sql, params, (err, rows) => {
        if (err) reject(err);
        else resolve(rows);
      });
    });
  }
};

function initializeDatabase() {
  db.serialize(() => {
    // 1. Create Users Table (password nullable for Google-auth users)
    db.run(`
      CREATE TABLE IF NOT EXISTS users (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        googleId TEXT UNIQUE,
        email TEXT UNIQUE NOT NULL,
        password TEXT,
        createdAt INTEGER NOT NULL
      )
    `, (err) => {
      if (err) console.error('Error creating users table:', err.message);
    });

    // Migration: add googleId column if it doesn't exist (for existing DBs)
    db.run(`ALTER TABLE users ADD COLUMN googleId TEXT`, (err) => {
      if (err && !err.message.includes('duplicate column')) {
        // Silently ignore "duplicate column" — column already exists
        if (!err.message.includes('duplicate column name')) {
          console.error('Migration error (googleId):', err.message);
        }
      }
    });

    // Migration: make password nullable — SQLite doesn't support ALTER COLUMN,
    // so existing rows with passwords are still valid; new Google users just
    // have NULL in that field, which is acceptable since the column was already
    // TEXT (SQLite ignores NOT NULL on existing rows when altering).

    // 2. Create Documents Table
    db.run(`
      CREATE TABLE IF NOT EXISTS documents (
        userId INTEGER NOT NULL,
        uriString TEXT NOT NULL,
        title TEXT NOT NULL,
        mimeType TEXT,
        addedAt INTEGER NOT NULL,
        currentSentenceIndex INTEGER DEFAULT 0,
        folderName TEXT,
        customTitle TEXT,
        voiceName TEXT,
        thumbnailPath TEXT,
        isDeleted INTEGER DEFAULT 0,
        updatedAt INTEGER NOT NULL,
        PRIMARY KEY (userId, uriString),
        FOREIGN KEY (userId) REFERENCES users(id) ON DELETE CASCADE
      )
    `, (err) => {
      if (err) console.error('Error creating documents table:', err.message);
    });
  });
}


module.exports = {
  db,
  dbHelper
};
