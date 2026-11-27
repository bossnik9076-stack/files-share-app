const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_syncvault_01";
const BOB_UID = "bob_attacker_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

const VALID_PIN_HASH =
  "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
const VALID_PIN_SALT = "0123456789abcdef0123456789abcdef";

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// --- 1. UNAUTHENTICATED ACCESS DENIAL ---

test("Unauthenticated user cannot read or write any SyncVault collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("files").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("security").doc("config").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("auditLogs").get());
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("file_1")
      .set({
        userId: ALICE_UID,
        name: "admit_card.pdf",
        folder: "SSC GD Docs",
        category: "PDF",
        mimeType: "application/pdf",
        sizeBytes: 1200,
        sourceDeviceId: "dev_1",
        sourceDeviceName: "Home PC",
        sourcePlatform: "PC",
        pinned: true,
        sensitive: true,
        createdAt: pastDate(),
        updatedAt: pastDate(),
      })
  );
});

// --- 2. SECURITY CONFIG (2-STEP VERIFICATION) ---

test("Owner can create & update security/config; non-owner and ghost fields rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  const configRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("security")
    .doc("config");

  await assertSucceeds(
    configRef.set({
      userId: ALICE_UID,
      pinHash: VALID_PIN_HASH,
      pinSalt: VALID_PIN_SALT,
      totpEnabled: false,
      requireEveryOpen: true,
      requireOnSensitiveFile: true,
      failedAttempts: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid partial update (failedAttempts)
  await assertSucceeds(
    configRef.update({
      failedAttempts: 1,
      updatedAt: pastDate(1000),
    })
  );

  // Valid policy update with TOTP secret
  await assertSucceeds(
    configRef.update({
      totpEnabled: true,
      totpSecret: "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",
      requireEveryOpen: true,
      requireOnSensitiveFile: true,
      failedAttempts: 0,
      updatedAt: pastDate(500),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    configRef.update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );

  // Reject shadow/ghost field injection
  await assertFails(
    configRef.update({
      isAdmin: true,
      updatedAt: pastDate(100),
    })
  );

  // Reject wrong docId (must be 'config')
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("security")
      .doc("other")
      .set({
        userId: ALICE_UID,
        pinHash: VALID_PIN_HASH,
        pinSalt: VALID_PIN_SALT,
        totpEnabled: false,
        requireEveryOpen: true,
        requireOnSensitiveFile: true,
        failedAttempts: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Cross-user isolation
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("security")
      .doc("config")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("security")
      .doc("config")
      .update({ failedAttempts: 0, updatedAt: pastDate(100) })
  );
});

// --- 3. VAULT FILES ---

test("Owner can list, create, update, delete vault files; invalid payloads & cross-user fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  // Empty subcollection list must succeed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("files").get()
  );

  // Create binary PDF file (Kotlin-mirrored map without 'id' field)
  const fileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("files")
    .doc("ssc_admit_2026");

  await assertSucceeds(
    fileRef.set({
      userId: ALICE_UID,
      name: "SSC_GD_Admit_Card.pdf",
      folder: "SSC GD Docs",
      category: "PDF",
      mimeType: "application/pdf",
      sizeBytes: 2048,
      contentBase64: "JVBERi0xLjQK",
      sourceDeviceId: "pc_home_01",
      sourceDeviceName: "Home Windows PC",
      sourcePlatform: "PC",
      pinned: true,
      sensitive: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update metadata (pin, folder, name)
  await assertSucceeds(
    fileRef.update({
      name: "SSC_GD_Admit_Card_Final.pdf",
      folder: "SSC GD Docs",
      pinned: false,
      sensitive: true,
      updatedAt: pastDate(1000),
    })
  );

  // Reject @DocumentId 'id' inside body
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("bad_doc")
      .set({
        id: "bad_doc",
        userId: ALICE_UID,
        name: "bad.txt",
        folder: "Personal",
        category: "NOTE",
        mimeType: "text/plain",
        sizeBytes: 10,
        noteText: "hello",
        sourceDeviceId: "dev_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("future_doc")
      .set({
        userId: ALICE_UID,
        name: "future.txt",
        folder: "Personal",
        category: "NOTE",
        mimeType: "text/plain",
        sizeBytes: 10,
        noteText: "hello",
        sourceDeviceId: "dev_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: new Date(Date.now() + 60000),
        updatedAt: new Date(Date.now() + 60000),
      })
  );

  // Cross-user read/list/delete denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("files").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("files").doc("ssc_admit_2026").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("files").doc("ssc_admit_2026").delete()
  );

  // Owner delete succeeds
  await assertSucceeds(fileRef.delete());
});

test("Google Drive-backed VaultFile allows large file metadata with valid driveFileId and rejects invalid providers/URLs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(10000);

  const driveFileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("files")
    .doc("drive_ssc_bundle_01");

  // Valid 15 MB Google Drive file metadata
  await assertSucceeds(
    driveFileRef.set({
      userId: ALICE_UID,
      name: "SSC_GD_Complete_Documents.pdf",
      folder: "SSC GD Docs",
      category: "PDF",
      mimeType: "application/pdf",
      sizeBytes: 15728640,
      storageProvider: "GOOGLE_DRIVE",
      driveFileId: "1aBcDeFgHiJkLmNoPqRsTuVwXyZ_0123",
      driveWebViewLink: "https://drive.google.com/file/d/1aBcDeFgHiJkLmNoPqRsTuVwXyZ_0123/view",
      sourceDeviceId: "phone_pixel_01",
      sourceDeviceName: "Pixel 8",
      sourcePlatform: "PHONE",
      pinned: true,
      sensitive: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject GOOGLE_DRIVE file missing driveFileId
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("drive_missing_id")
      .set({
        userId: ALICE_UID,
        name: "missing_id.pdf",
        folder: "Personal",
        category: "PDF",
        mimeType: "application/pdf",
        sizeBytes: 5000000,
        storageProvider: "GOOGLE_DRIVE",
        sourceDeviceId: "phone_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject non-HTTPS driveWebViewLink (XSS / unsafe scheme)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("drive_bad_link")
      .set({
        userId: ALICE_UID,
        name: "bad_link.pdf",
        folder: "Personal",
        category: "PDF",
        mimeType: "application/pdf",
        sizeBytes: 100000,
        storageProvider: "GOOGLE_DRIVE",
        driveFileId: "1validDriveId123",
        driveWebViewLink: "javascript:alert(1)",
        sourceDeviceId: "phone_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject invalid storageProvider enum
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("bad_provider")
      .set({
        userId: ALICE_UID,
        name: "bad.pdf",
        folder: "Personal",
        category: "PDF",
        mimeType: "application/pdf",
        sizeBytes: 1000,
        storageProvider: "TELEGRAM",
        sourceDeviceId: "phone_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject oversized inline FIRESTORE file (> 550 KB)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("oversized_firestore")
      .set({
        userId: ALICE_UID,
        name: "too_big.pdf",
        folder: "Personal",
        category: "PDF",
        mimeType: "application/pdf",
        sizeBytes: 2000000,
        storageProvider: "FIRESTORE",
        sourceDeviceId: "phone_1",
        sourceDeviceName: "Pixel",
        sourcePlatform: "PHONE",
        pinned: false,
        sensitive: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(driveFileRef.delete());
});

// --- 4. LINKED DEVICES & TERMINAL REVOKED LOCK ---

test("Owner can register/update devices; REVOKED status is terminal; cross-user denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  const devRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("devices")
    .doc("pc_home_01");

  await assertSucceeds(
    devRef.set({
      userId: ALICE_UID,
      name: "Home Windows PC",
      platform: "WINDOWS",
      status: "PENDING_PAIR",
      pairingCode: "482910",
      trusted: false,
      lastSeenAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // PC verifies Google account & pairing code -> awaits phone approval
  await assertSucceeds(
    devRef.update({
      status: "AWAITING_APPROVAL",
      lastSeenAt: pastDate(3000),
      updatedAt: pastDate(3000),
    })
  );

  // Approve pairing on phone
  await assertSucceeds(
    devRef.update({
      status: "ACTIVE",
      trusted: true,
      lastSeenAt: pastDate(2000),
      updatedAt: pastDate(2000),
    })
  );

  // Revoke device
  await assertSucceeds(
    devRef.update({
      status: "REVOKED",
      trusted: false,
      updatedAt: pastDate(1000),
    })
  );

  // Terminal state lock: cannot un-revoke once REVOKED
  await assertFails(
    devRef.update({
      status: "ACTIVE",
      trusted: true,
      updatedAt: pastDate(500),
    })
  );

  // Cross-user access denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("devices").get()
  );

  // Owner can delete revoked device record
  await assertSucceeds(devRef.delete());
});

// --- 5. APPEND-ONLY AUDIT LOGS ---

test("Owner can append and read audit logs; updates are strictly forbidden", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const logRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("auditLogs")
    .doc("log_01");

  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      eventType: "VERIFY_SUCCESS",
      summary: "2-Step Verification passed on Pixel 8",
      deviceName: "Pixel 8",
      severity: "SUCCESS",
      createdAt: pastDate(2000),
    })
  );

  // List own logs succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("auditLogs").get()
  );

  // Audit logs are append-only (no updates)
  await assertFails(
    logRef.update({
      summary: "Tampered log",
    })
  );

  // Cross-user denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("auditLogs").get()
  );
});
