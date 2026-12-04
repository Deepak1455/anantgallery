const admin = require('firebase-admin');

// Initialize Firebase Admin SDK using Environment Variables or default app initialization
if (!admin.apps.length) {
  try {
    if (process.env.FIREBASE_SERVICE_ACCOUNT_KEY) {
      const serviceAccount = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT_KEY);
      admin.initializeApp({
        credential: admin.credential.cert(serviceAccount),
      });
    } else {
      admin.initializeApp({
        credential: admin.credential.applicationDefault(),
      });
    }
  } catch (e) {
    console.error('Firebase Admin init error:', e);
  }
}

/**
 * Vercel Serverless Endpoint: POST /api/send-chat-notification
 * Authenticates the sender via Firebase Auth ID Token and manages FCM topic registrations & messaging.
 * Supports Zero-Firestore Secret FCM Topic routing (topic: `uid_<uid>`), direct FCM tokens, and data-only Telegram-style rendering.
 */
module.exports = async (req, res) => {
  // Enforce CORS and POST method
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization');

  if (req.method === 'OPTIONS') {
    return res.status(200).end();
  }

  if (req.method !== 'POST') {
    return res.status(405).json({ ok: false, error: 'Method Not Allowed' });
  }

  try {
    // 1. Security Verification: Validate Bearer ID Token
    const authHeader = req.headers.authorization || '';
    if (!authHeader.startsWith('Bearer ')) {
      return res.status(401).json({ ok: false, error: 'Unauthorized: Missing Bearer Token' });
    }

    const idToken = authHeader.split('Bearer ')[1].trim();
    const decodedToken = await admin.auth().verifyIdToken(idToken);
    const authenticatedUid = decodedToken.uid;

    const {
      type,
      fcmToken,
      recipientUid,
      recipientFcmToken,
      targetChannelId,
      chatId,
      senderUid,
      senderName,
      senderEmail,
      senderPhotoUrl,
      messageType,
      messagePreview,
      messageId,
      deliveryMode,
      richMode,
    } = req.body || {};

    const channelIdToUse = targetChannelId || 'anant_secure_chat_v3';
    const activeToken = (fcmToken || recipientFcmToken || '').trim();

    // 2. Handle Zero-Firestore Device Registration
    if (type === 'register_device') {
      if (!activeToken) {
        return res.status(400).json({ ok: false, error: 'Missing fcmToken for device registration' });
      }

      const topicName = `uid_${authenticatedUid}`;
      await admin.messaging().subscribeToTopic([activeToken], topicName);
      return res.status(200).json({
        ok: true,
        action: 'registered',
        uid: authenticatedUid,
        topic: topicName,
        richMode: req.body?.richMode === true,
      });
    }

    // 3. Handle Zero-Firestore Device Unregistration
    if (type === 'unregister_device') {
      if (!activeToken) {
        return res.status(400).json({ ok: false, error: 'Missing fcmToken for device unregistration' });
      }

      const topicName = `uid_${authenticatedUid}`;
      try {
        await admin.messaging().unsubscribeFromTopic([activeToken], topicName);
      } catch (_e) {}
      return res.status(200).json({
        ok: true,
        action: 'unregistered',
        uid: authenticatedUid,
        topic: topicName,
      });
    }

    // 3.5. Handle Zero-Firestore Instant Thread Clear
    if (type === 'clear_thread') {
      return res.status(200).json({
        ok: true,
        action: 'clear_thread',
        chatId: String(chatId || ''),
        uid: authenticatedUid,
        clearedAt: Date.now(),
      });
    }

    // 4. Handle Zero-Firestore Live Test Push
    if (type === 'test_push') {
      const isDataOnlyTest = deliveryMode === 'data_only' || richMode === true;
      const testMessage = {
        android: {
          priority: 'high',
          notification: {
            channelId: channelIdToUse,
            sound: 'default',
            defaultVibrateTimings: true,
            notificationPriority: 'PRIORITY_MAX',
            visibility: 'PRIVATE',
            clickAction: 'OPEN_SECURE_CHAT',
          },
        },
        data: {
          type: 'test_push',
          senderName: String(senderName || 'Anant Tester'),
          senderEmail: String(senderEmail || ''),
          senderPhotoUrl: String(senderPhotoUrl || ''),
          senderUid: String(authenticatedUid),
          chatId: 'test_push_room',
          messagePreview: String(messagePreview || 'Test notification delivered successfully!'),
          sentAt: String(Date.now()),
        },
      };

      if (!isDataOnlyTest) {
        testMessage.notification = {
          title: 'Anant Secure Chat',
          body: String(messagePreview || 'Test notification delivered successfully!'),
        };
      }

      if (activeToken) {
        testMessage.token = activeToken;
      } else {
        testMessage.topic = `uid_${authenticatedUid}`;
      }

      const response = await admin.messaging().send(testMessage);
      return res.status(200).json({
        ok: true,
        type: 'test_push',
        messageId: response,
        deliveredVia: activeToken ? 'direct_token' : 'secret_topic',
      });
    }

    // 5. Secure Chat Push Notification Dispatch
    const effectiveSenderUid = senderUid || authenticatedUid;

    // Anti-Spoofing Check
    if (authenticatedUid !== effectiveSenderUid) {
      return res.status(403).json({ ok: false, error: 'Forbidden: senderUid mismatch' });
    }

    const isPhoto = (messageType && messageType.toLowerCase() === 'photo') || (messagePreview && messagePreview.includes('Photo'));
    const safePreview = isPhoto
      ? 'Sent a view-limit protected photo'
      : (messagePreview || 'New secure message');

    const cleanSenderName = String(senderName || 'Anant Secure Chat').replace(/[\uD83C-\uDBFF\uDC00-\uDFFF]/g, '').trim();
    const isDataOnly = deliveryMode === 'data_only' || richMode === true;

    const fcmMessage = {
      android: {
        priority: 'high',
        notification: {
          channelId: channelIdToUse,
          sound: 'default',
          defaultVibrateTimings: true,
          notificationPriority: 'PRIORITY_MAX',
          visibility: 'PRIVATE',
          clickAction: 'OPEN_SECURE_CHAT',
          tag: String(chatId || ''),
        },
      },
      data: {
        type: String(type || 'secure_chat'),
        chatId: String(chatId || ''),
        senderUid: String(effectiveSenderUid || ''),
        senderName: String(cleanSenderName || ''),
        senderEmail: String(senderEmail || ''),
        senderPhotoUrl: String(senderPhotoUrl || ''),
        messageType: String(messageType || 'text'),
        messagePreview: String(safePreview),
        messageId: String(messageId || ''),
        sentAt: String(Date.now()),
      },
    };

    if (!isDataOnly) {
      fcmMessage.notification = {
        title: cleanSenderName || 'Anant Secure Chat',
        body: String(safePreview),
      };
    }

    if (activeToken) {
      fcmMessage.token = activeToken;
    } else if (recipientUid && recipientUid.trim() !== '') {
      fcmMessage.topic = `uid_${recipientUid.trim()}`;
    } else {
      return res.status(400).json({ ok: false, error: 'Missing recipientUid or fcmToken' });
    }

    const response = await admin.messaging().send(fcmMessage);
    return res.status(200).json({
      ok: true,
      messageId: response,
      deliveredVia: activeToken ? 'direct_token' : 'secret_topic',
    });

  } catch (error) {
    console.error('Error in send-chat-notification serverless function:', error);
    return res.status(500).json({ ok: false, error: error.message || 'Internal Server Error' });
  }
};
