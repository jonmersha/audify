const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const path = require('path');
require('dotenv').config();

const { db } = require('./database');
const authRoutes = require('./routes/auth');
const documentRoutes = require('./routes/documents');

const app = express();

// Middleware
app.use(helmet());
app.use(cors());
app.use(express.json({ limit: '10mb' }));
app.use(express.urlencoded({ extended: true, limit: '10mb' }));

// Routes
app.use('/api/auth', authRoutes);
app.use('/api/documents', documentRoutes);

// Base route
app.get('/', (req, res) => {
  res.json({
    message: 'Welcome to the CleanReader Backend Sync API!',
    version: '1.0.0',
    status: 'healthy',
    timestamp: Date.now()
  });
});

// Global Error Handler
app.use((err, req, res, next) => {
  console.error('Unhandled error:', err.stack);
  res.status(err.status || 500).json({
    message: err.message || 'An unexpected error occurred on the server',
    error: process.env.NODE_ENV === 'development' ? err.stack : {}
  });
});

// Start Server
const PORT = process.env.PORT || 5000;
const server = app.listen(PORT, '0.0.0.0', () => {
  console.log(`========================================`);
  console.log(`CleanReader API Server is running!`);
  console.log(`Port:     ${PORT}`);
  console.log(`Env:      ${process.env.NODE_ENV || 'development'}`);
  console.log(`Address:  http://localhost:${PORT}`);
  console.log(`========================================`);
});

// Graceful Shutdown
process.on('SIGTERM', () => {
  console.log('SIGTERM signal received. Closing server and database...');
  server.close(() => {
    db.close((err) => {
      if (err) console.error('Error closing SQLite DB:', err.message);
      else console.log('SQLite database closed successfully.');
      process.exit(0);
    });
  });
});
