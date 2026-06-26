/**
 * Firebase Admin SDK initializer.
 * Reads credentials from environment variables so no service-account JSON
 * file needs to be committed to version control.
 *
 * Required env vars (add to backend/.env):
 *   FIREBASE_PROJECT_ID
 *   FIREBASE_CLIENT_EMAIL
 *   FIREBASE_PRIVATE_KEY   (paste value verbatim — \n sequences are handled below)
 */
const admin = require('firebase-admin');
require('dotenv').config();

let firebaseApp = null;

function getFirebaseAdmin() {
  if (firebaseApp) return firebaseApp;

  const projectId   = process.env.FIREBASE_PROJECT_ID;
  const clientEmail = process.env.FIREBASE_CLIENT_EMAIL;
  const privateKey  = process.env.FIREBASE_PRIVATE_KEY
    ? process.env.FIREBASE_PRIVATE_KEY.replace(/\\n/g, '\n')
    : undefined;

  if (!projectId || !clientEmail || !privateKey) {
    throw new Error(
      'Firebase Admin credentials missing. Set FIREBASE_PROJECT_ID, ' +
      'FIREBASE_CLIENT_EMAIL, and FIREBASE_PRIVATE_KEY in your .env file.\n' +
      'Generate a service account key from Firebase Console → Project Settings → Service Accounts.'
    );
  }

  firebaseApp = admin.initializeApp({
    credential: admin.credential.cert({ projectId, clientEmail, privateKey }),
  });

  return firebaseApp;
}

/**
 * Verify a Firebase ID token (issued by Firebase Auth after Google Sign-In).
 * Returns the decoded token payload on success, throws on failure.
 */
async function verifyFirebaseIdToken(idToken) {
  getFirebaseAdmin(); // ensure initialized
  return admin.auth().verifyIdToken(idToken);
}

module.exports = { verifyFirebaseIdToken };
