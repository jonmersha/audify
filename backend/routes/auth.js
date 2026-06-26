const express = require('express');
const router = express.Router();
const bcrypt = require('bcryptjs');
const jwt = require('jsonwebtoken');
const { dbHelper } = require('../database');
const auth = require('../middleware/auth');
const { verifyFirebaseIdToken } = require('../firebaseAdmin');
require('dotenv').config();


const JWT_SECRET = process.env.JWT_SECRET || 'clean_reader_jwt_secret_key_2468101214_2026';

// @route   POST api/auth/register
// @desc    Register a new user
// @access  Public
router.post('/register', async (req, res) => {
  const { email, password } = req.body;

  if (!email || !password) {
    return res.status(400).json({ message: 'Please enter all fields' });
  }

  try {
    // Check for existing user
    const existingUser = await dbHelper.get('SELECT * FROM users WHERE email = ?', [email.toLowerCase().trim()]);
    if (existingUser) {
      return res.status(400).json({ message: 'User already exists' });
    }

    // Hash password
    const salt = await bcrypt.genSalt(10);
    const hashedPassword = await bcrypt.hash(password, salt);

    // Insert user
    const result = await dbHelper.run(
      'INSERT INTO users (email, password, createdAt) VALUES (?, ?, ?)',
      [email.toLowerCase().trim(), hashedPassword, Date.now()]
    );

    // Create JWT Token
    const payload = {
      id: result.lastID,
      email: email.toLowerCase().trim()
    };

    jwt.sign(payload, JWT_SECRET, { expiresIn: '30d' }, (err, token) => {
      if (err) throw err;
      res.status(201).json({
        token,
        user: {
          id: result.lastID,
          email: email.toLowerCase().trim()
        }
      });
    });
  } catch (err) {
    console.error('Registration error:', err.message);
    res.status(500).json({ message: 'Server error during registration' });
  }
});

// @route   POST api/auth/login
// @desc    Authenticate user & get token
// @access  Public
router.post('/login', async (req, res) => {
  const { email, password } = req.body;

  if (!email || !password) {
    return res.status(400).json({ message: 'Please enter all fields' });
  }

  try {
    // Check for user
    const user = await dbHelper.get('SELECT * FROM users WHERE email = ?', [email.toLowerCase().trim()]);
    if (!user) {
      return res.status(400).json({ message: 'Invalid credentials' });
    }

    // Validate password
    const isMatch = await bcrypt.compare(password, user.password);
    if (!isMatch) {
      return res.status(400).json({ message: 'Invalid credentials' });
    }

    // Create JWT Token
    const payload = {
      id: user.id,
      email: user.email
    };

    jwt.sign(payload, JWT_SECRET, { expiresIn: '30d' }, (err, token) => {
      if (err) throw err;
      res.json({
        token,
        user: {
          id: user.id,
          email: user.email
        }
      });
    });
  } catch (err) {
    console.error('Login error:', err.message);
    res.status(500).json({ message: 'Server error during login' });
  }
});

// @route   GET api/auth/me
// @desc    Get current user data
// @access  Private
router.get('/me', auth, async (req, res) => {
  try {
    const user = await dbHelper.get('SELECT id, email, createdAt FROM users WHERE id = ?', [req.user.id]);
    res.json(user);
  } catch (err) {
    console.error('Fetch user error:', err.message);
    res.status(500).json({ message: 'Server error fetching user details' });
  }
});

// @route   POST api/auth/google
// @desc    Sign in / register via Google (Firebase ID token)
// @access  Public
// Flow:
//   1. Android app signs in with Google via Firebase Auth
//   2. Android sends the Firebase ID token here
//   3. We verify the token using Firebase Admin SDK
//   4. We upsert the user row (by googleId, fallback to email)
//   5. We return our own backend JWT so the app can call /api/documents/sync
router.post('/google', async (req, res) => {
  const { idToken } = req.body;
  if (!idToken) {
    return res.status(400).json({ message: 'idToken is required' });
  }

  try {
    // Verify token is genuine and not expired
    const decoded = await verifyFirebaseIdToken(idToken);
    const { uid: googleId, email, name: displayName } = decoded;

    if (!email) {
      return res.status(400).json({ message: 'Google account has no email address' });
    }

    // Check if user exists by googleId first, then by email (handles accounts
    // created before Google Sign-In was added)
    let user = await dbHelper.get(
      'SELECT * FROM users WHERE googleId = ? OR email = ?',
      [googleId, email.toLowerCase()]
    );

    if (!user) {
      // First-time Google sign-in — create the user
      const result = await dbHelper.run(
        'INSERT INTO users (googleId, email, password, createdAt) VALUES (?, ?, NULL, ?)',
        [googleId, email.toLowerCase(), Date.now()]
      );
      user = { id: result.lastID, email: email.toLowerCase(), googleId };
    } else if (!user.googleId) {
      // Existing email/password user is now linking their Google account
      await dbHelper.run(
        'UPDATE users SET googleId = ? WHERE id = ?',
        [googleId, user.id]
      );
      user.googleId = googleId;
    }

    // Issue a backend JWT (30-day expiry)
    const payload = { id: user.id, email: user.email };
    jwt.sign(payload, JWT_SECRET, { expiresIn: '30d' }, (err, token) => {
      if (err) throw err;
      res.json({
        token,
        user: {
          id: user.id,
          email: user.email,
          displayName: displayName || null,
          googleId: user.googleId,
        },
      });
    });
  } catch (err) {
    if (err.code === 'auth/id-token-expired') {
      return res.status(401).json({ message: 'Google ID token expired. Please sign in again.' });
    }
    if (err.code === 'auth/argument-error' || err.code === 'auth/invalid-id-token') {
      return res.status(401).json({ message: 'Invalid Google ID token.' });
    }
    if (err.message && err.message.includes('Firebase Admin credentials missing')) {
      console.error('Firebase Admin not configured:', err.message);
      return res.status(503).json({
        message: 'Google sign-in is not configured on the server. Contact the administrator.',
      });
    }
    console.error('Google auth error:', err);
    res.status(500).json({ message: 'Server error during Google authentication' });
  }
});

module.exports = router;

