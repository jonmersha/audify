const express = require('express');
const router = express.Router();
const { dbHelper } = require('../database');
const auth = require('../middleware/auth');

// @route   GET api/documents
// @desc    Get all documents for the authenticated user
// @access  Private
router.get('/', auth, async (req, res) => {
  try {
    const userId = req.user.id;
    const documents = await dbHelper.all(
      'SELECT * FROM documents WHERE userId = ? ORDER BY addedAt DESC',
      [userId]
    );
    
    // Map database 0/1 integers to booleans
    const formattedDocs = documents.map(doc => ({
      ...doc,
      isDeleted: doc.isDeleted === 1
    }));

    res.json(formattedDocs);
  } catch (err) {
    console.error('Error fetching documents:', err.message);
    res.status(500).json({ message: 'Server error fetching documents' });
  }
});

// @route   POST api/documents
// @desc    Add or update (upsert) a single document metadata
// @access  Private
router.post('/', auth, async (req, res) => {
  const {
    uriString,
    title,
    mimeType,
    addedAt,
    currentSentenceIndex,
    folderName,
    customTitle,
    voiceName,
    thumbnailPath,
    isDeleted
  } = req.body;

  if (!uriString || !title) {
    return res.status(400).json({ message: 'uriString and title are required' });
  }

  try {
    const userId = req.user.id;
    const now = Date.now();
    const isDelVal = isDeleted ? 1 : 0;

    // Check if document already exists
    const existing = await dbHelper.get(
      'SELECT * FROM documents WHERE userId = ? AND uriString = ?',
      [userId, uriString]
    );

    if (existing) {
      // Update existing document
      await dbHelper.run(
        `UPDATE documents 
         SET title = ?, mimeType = ?, currentSentenceIndex = ?, folderName = ?, 
             customTitle = ?, voiceName = ?, thumbnailPath = ?, isDeleted = ?, updatedAt = ? 
         WHERE userId = ? AND uriString = ?`,
        [
          title,
          mimeType || existing.mimeType,
          currentSentenceIndex !== undefined ? currentSentenceIndex : existing.currentSentenceIndex,
          folderName !== undefined ? folderName : existing.folderName,
          customTitle !== undefined ? customTitle : existing.customTitle,
          voiceName !== undefined ? voiceName : existing.voiceName,
          thumbnailPath !== undefined ? thumbnailPath : existing.thumbnailPath,
          isDelVal,
          now,
          userId,
          uriString
        ]
      );
    } else {
      // Insert new document
      await dbHelper.run(
        `INSERT INTO documents 
         (userId, uriString, title, mimeType, addedAt, currentSentenceIndex, folderName, customTitle, voiceName, thumbnailPath, isDeleted, updatedAt) 
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          userId,
          uriString,
          title,
          mimeType || null,
          addedAt || now,
          currentSentenceIndex || 0,
          folderName || null,
          customTitle || null,
          voiceName || null,
          thumbnailPath || null,
          isDelVal,
          now
        ]
      );
    }

    const updatedDoc = await dbHelper.get(
      'SELECT * FROM documents WHERE userId = ? AND uriString = ?',
      [userId, uriString]
    );
    
    updatedDoc.isDeleted = updatedDoc.isDeleted === 1;
    res.json(updatedDoc);
  } catch (err) {
    console.error('Error saving document:', err.message);
    res.status(500).json({ message: 'Server error saving document' });
  }
});

// @route   POST api/documents/sync
// @desc    Two-way delta sync for offline-first replication
// @access  Private
router.post('/sync', auth, async (req, res) => {
  const userId = req.user.id;
  const { lastSyncTimestamp = 0, localChanges = [] } = req.body;
  const serverSyncTime = Date.now();

  try {
    // Process local changes sent by client
    for (const change of localChanges) {
      const {
        uriString,
        title,
        mimeType,
        addedAt,
        currentSentenceIndex = 0,
        folderName = null,
        customTitle = null,
        voiceName = null,
        thumbnailPath = null,
        isDeleted = false,
        updatedAt = serverSyncTime
      } = change;

      if (!uriString || !title) continue;

      const isDelVal = isDeleted ? 1 : 0;

      // Fetch current server version
      const serverDoc = await dbHelper.get(
        'SELECT * FROM documents WHERE userId = ? AND uriString = ?',
        [userId, uriString]
      );

      if (!serverDoc) {
        // Document does not exist on server, create it
        await dbHelper.run(
          `INSERT INTO documents 
           (userId, uriString, title, mimeType, addedAt, currentSentenceIndex, folderName, customTitle, voiceName, thumbnailPath, isDeleted, updatedAt) 
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
          [
            userId,
            uriString,
            title,
            mimeType || null,
            addedAt || serverSyncTime,
            currentSentenceIndex,
            folderName,
            customTitle,
            voiceName,
            thumbnailPath,
            isDelVal,
            updatedAt
          ]
        );
      } else {
        // Document exists. Compare updatedAt timestamps to handle conflicts.
        // If client's change is newer or progress is advanced, update server
        if (updatedAt > serverDoc.updatedAt || currentSentenceIndex > serverDoc.currentSentenceIndex) {
          await dbHelper.run(
            `UPDATE documents 
             SET title = ?, mimeType = ?, currentSentenceIndex = ?, folderName = ?, 
                 customTitle = ?, voiceName = ?, thumbnailPath = ?, isDeleted = ?, updatedAt = ? 
             WHERE userId = ? AND uriString = ?`,
            [
              title,
              mimeType || serverDoc.mimeType,
              Math.max(currentSentenceIndex, serverDoc.currentSentenceIndex),
              folderName !== null ? folderName : serverDoc.folderName,
              customTitle !== null ? customTitle : serverDoc.customTitle,
              voiceName !== null ? voiceName : serverDoc.voiceName,
              thumbnailPath !== null ? thumbnailPath : serverDoc.thumbnailPath,
              isDelVal,
              updatedAt,
              userId,
              uriString
            ]
          );
        }
      }
    }

    // Retrieve remote changes (updated on server since the client's last sync)
    const remoteChanges = await dbHelper.all(
      'SELECT * FROM documents WHERE userId = ? AND updatedAt > ?',
      [userId, lastSyncTimestamp]
    );

    const formattedRemoteChanges = remoteChanges.map(doc => ({
      ...doc,
      isDeleted: doc.isDeleted === 1
    }));

    res.json({
      serverChanges: formattedRemoteChanges,
      syncTimestamp: serverSyncTime
    });
  } catch (err) {
    console.error('Error during synchronization:', err.message);
    res.status(500).json({ message: 'Server error during sync' });
  }
});

// @route   DELETE api/documents/:uriHash
// @desc    Delete a document (permanently or soft-delete)
// @access  Private
router.delete('/:uriHash', auth, async (req, res) => {
  const { uriHash } = req.params;
  const { permanent = 'false' } = req.query;

  try {
    const userId = req.user.id;
    
    // Find the document to check its actual uriString
    const doc = await dbHelper.get(
      'SELECT * FROM documents WHERE userId = ? AND (uriString = ? OR uriString LIKE ?)',
      [userId, uriHash, `%${uriHash}`]
    );

    if (!doc) {
      return res.status(404).json({ message: 'Document not found' });
    }

    if (permanent === 'true') {
      await dbHelper.run(
        'DELETE FROM documents WHERE userId = ? AND uriString = ?',
        [userId, doc.uriString]
      );
      res.json({ message: 'Document permanently deleted from cloud', uriString: doc.uriString });
    } else {
      // Soft delete
      await dbHelper.run(
        'UPDATE documents SET isDeleted = 1, updatedAt = ? WHERE userId = ? AND uriString = ?',
        [Date.now(), userId, doc.uriString]
      );
      res.json({ message: 'Document soft-deleted (marked as deleted)', uriString: doc.uriString });
    }
  } catch (err) {
    console.error('Error deleting document:', err.message);
    res.status(500).json({ message: 'Server error during deletion' });
  }
});

module.exports = router;
