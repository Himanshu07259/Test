const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function pastDate(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

test("Unauthenticated user: denied all reads and writes across collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = pastDate();

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("folders").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("documents").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("folders")
      .doc("folder_1")
      .set({
        userId: ALICE_UID,
        name: "Physics",
        version: 1,
        updatedAtClientMs: Date.now(),
        updatedByDeviceId: "dev_a",
        deleted: false,
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("preferences")
      .doc("reading")
      .get()
  );
});

test("Cross-user isolation: Alice cannot read, list, write, or delete Bob's data", async () => {
  const created = pastDate(10000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("folders")
      .doc("bob_folder")
      .set({
        userId: BOB_UID,
        name: "Bob Private",
        version: 1,
        updatedAtClientMs: 1000,
        updatedByDeviceId: "bob_tablet",
        deleted: false,
        createdAt: created,
        updatedAt: created,
      });
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("documents")
      .doc("bob_doc")
      .set({
        userId: BOB_UID,
        title: "Quantum Notes",
        contentHash: "0123456789abcdef0123456789abcdef",
        fileSizeBytes: 2048,
        pageCount: 12,
        lastReadPage: 3,
        lastZoomScale: 1.0,
        scrollMode: "VERTICAL_CONTINUOUS",
        rotationDegrees: 0,
        version: 1,
        updatedAtClientMs: 1000,
        updatedByDeviceId: "bob_tablet",
        deleted: false,
        createdAt: created,
        updatedAt: created,
      });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("folders").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("folders")
      .doc("bob_folder")
      .get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("documents")
      .doc("bob_doc")
      .update({
        title: "Hijacked",
        updatedAt: pastDate(),
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("documents")
      .doc("bob_doc")
      .delete()
  );
});

test("Owner folders & documents: Kotlin create, partial update, immutable guards, and list queries", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(10000);

  // Create root folder (omits parentFolderId)
  const folderRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("folders")
    .doc("f_math");
  await assertSucceeds(
    folderRef.set({
      userId: ALICE_UID,
      name: "Linear Algebra",
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Rename folder (partial update preserving createdAt & userId)
  await assertSucceeds(
    folderRef.update({
      name: "Linear Algebra II",
      version: 2,
      updatedAtClientMs: 2000,
      updatedByDeviceId: "phone_2",
      deleted: false,
      updatedAt: pastDate(1000),
    })
  );

  // Create PDF document mirroring FirestoreRemoteDataSource.upsertDocument
  const docRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("documents")
    .doc("doc_strang");
  await assertSucceeds(
    docRef.set({
      userId: ALICE_UID,
      folderId: "f_math",
      title: "Gilbert Strang Ch 1",
      contentHash: "a1b2c3d4e5f60718293a4b5c6d7e8f90",
      fileSizeBytes: 512000,
      pageCount: 120,
      driveFileId: "drive_file_xyz",
      lastReadPage: 0,
      lastZoomScale: 1.0,
      scrollMode: "VERTICAL_CONTINUOUS",
      rotationDegrees: 0,
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Update reading progress & scroll mode from Device B
  await assertSucceeds(
    docRef.update({
      title: "Gilbert Strang Ch 1",
      pageCount: 120,
      lastReadPage: 74,
      lastZoomScale: 1.5,
      scrollMode: "HORIZONTAL_PAGER",
      rotationDegrees: 90,
      version: 2,
      updatedAtClientMs: 3000,
      updatedByDeviceId: "phone_2",
      deleted: false,
      updatedAt: pastDate(500),
    })
  );

  // Reject changing immutable contentHash or createdAt or invalid zoom/rotation
  await assertFails(
    docRef.update({
      contentHash: "ffffffffffffffffffffffffffffffff",
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    docRef.update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );
  await assertFails(
    docRef.update({
      lastZoomScale: 0.5,
      updatedAt: pastDate(100),
    })
  );
  await assertFails(
    docRef.update({
      rotationDegrees: 45,
      updatedAt: pastDate(100),
    })
  );

  // Reject storing @DocumentId "id" key on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("folders")
      .doc("f_bad")
      .set({
        id: "f_bad",
        userId: ALICE_UID,
        name: "Bad",
        version: 1,
        updatedAtClientMs: 1000,
        updatedByDeviceId: "tablet_1",
        deleted: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("folders")
      .doc("f_future")
      .set({
        userId: ALICE_UID,
        name: "Future",
        version: 1,
        updatedAtClientMs: 1000,
        updatedByDeviceId: "tablet_1",
        deleted: false,
        createdAt: new Date(Date.now() + 60000),
        updatedAt: new Date(Date.now() + 60000),
      })
  );

  // List queries succeed on owner collections
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("folders").get()
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("documents").get()
  );
});

test("Annotations, bookmarks, preferences, and devices mirror Kotlin payloads and validations", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(8000);
  const docRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("documents")
    .doc("doc_1");

  await assertSucceeds(
    docRef.set({
      userId: ALICE_UID,
      title: "Paper",
      contentHash: "00112233445566778899aabbccddeeff",
      fileSizeBytes: 1024,
      pageCount: 10,
      lastReadPage: 0,
      lastZoomScale: 1.0,
      scrollMode: "VERTICAL_CONTINUOUS",
      rotationDegrees: 0,
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Annotation create + tombstone update
  const annRef = docRef.collection("annotations").doc("ann_1");
  await assertSucceeds(
    annRef.set({
      userId: ALICE_UID,
      documentId: "doc_1",
      pageIndex: 2,
      type: "TEXT_HIGHLIGHT",
      colorArgb: 4294828103,
      strokeWidthNorm: 0.004,
      opacity: 0.42,
      payloadJson: '{"rects":[{"left":0.1,"top":0.2,"right":0.8,"bottom":0.24}]}',
      anchorText: "Cloud synchronization across devices",
      version: 1,
      updatedAtClientMs: 1200,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    annRef.update({
      deleted: true,
      version: 2,
      updatedAtClientMs: 2200,
      updatedByDeviceId: "phone_2",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    docRef.collection("annotations").doc("ann_bad").set({
      userId: ALICE_UID,
      documentId: "doc_1",
      pageIndex: 0,
      type: "UNKNOWN_TOOL",
      colorArgb: 0,
      strokeWidthNorm: 0.004,
      opacity: 1.0,
      payloadJson: "{}",
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Bookmark create & update
  const bmRef = docRef.collection("bookmarks").doc("bm_1");
  await assertSucceeds(
    bmRef.set({
      userId: ALICE_UID,
      documentId: "doc_1",
      pageIndex: 4,
      label: "Key Theorem",
      version: 1,
      updatedAtClientMs: 1200,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    bmRef.update({
      label: "Key Theorem (Revised)",
      version: 2,
      updatedAtClientMs: 1500,
      updatedByDeviceId: "phone_2",
      updatedAt: pastDate(400),
    })
  );

  // Update syncPaused & favorite booleans (and reject invalid non-bool types)
  await assertSucceeds(
    docRef.update({
      syncPaused: true,
      favorite: true,
      version: 2,
      updatedAtClientMs: 2000,
      updatedByDeviceId: "tablet_1",
      updatedAt: pastDate(600),
    })
  );
  await assertFails(
    docRef.update({
      syncPaused: "yes",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    docRef.update({
      favorite: 1,
      updatedAt: pastDate(500),
    })
  );

  // Preferences 'reading' doc only
  const prefRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("preferences")
    .doc("reading");
  await assertSucceeds(
    prefRef.set({
      userId: ALICE_UID,
      defaultScrollMode: "VERTICAL_CONTINUOUS",
      pageSpacingDp: 12,
      wifiOnlySync: false,
      autoDownloadCloudPdfs: true,
      darkStudyTheme: false,
      openMultipleWindows: false,
      extendedScreenOn: false,
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    prefRef.update({
      openMultipleWindows: true,
      extendedScreenOn: true,
      version: 2,
      updatedAtClientMs: 2000,
      updatedByDeviceId: "phone_2",
      updatedAt: pastDate(400),
    })
  );
  await assertFails(
    prefRef.update({
      openMultipleWindows: "true",
      updatedAt: pastDate(300),
    })
  );
  await assertFails(
    prefRef.update({
      extendedScreenOn: 600,
      updatedAt: pastDate(300),
    })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("preferences")
      .doc("other_doc")
      .set({
        userId: ALICE_UID,
        defaultScrollMode: "VERTICAL_CONTINUOUS",
        pageSpacingDp: 12,
        wifiOnlySync: false,
        autoDownloadCloudPdfs: true,
        darkStudyTheme: false,
        version: 1,
        updatedAtClientMs: 1000,
        updatedByDeviceId: "tablet_1",
        createdAt: created,
        updatedAt: created,
      })
  );

  // Device registration & listing
  const devRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("devices")
    .doc("tablet_1");
  await assertSucceeds(
    devRef.set({
      userId: ALICE_UID,
      deviceName: "Pixel Tablet",
      platform: "Android",
      lastSyncMs: 1000,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(docRef.collection("annotations").get());
  await assertSucceeds(docRef.collection("bookmarks").get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").get()
  );
});

test("Optional fields parity: omit on create, populate on update, and clear via empty/subsequent updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(10000);

  // 1. Folder: created WITHOUT parentFolderId -> updated without parentFolderId -> updated with parentFolderId
  const fRef = aliceDb.collection("users").doc(ALICE_UID).collection("folders").doc("f_opt_test");
  await assertSucceeds(fRef.set({
    userId: ALICE_UID,
    name: "Root",
    version: 1,
    updatedAtClientMs: 1000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    createdAt: created,
    updatedAt: created,
  }));
  await assertSucceeds(fRef.update({
    name: "Root Renamed",
    version: 2,
    updatedAtClientMs: 2000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    updatedAt: pastDate(500),
  }));
  await assertSucceeds(fRef.update({
    name: "Nested",
    parentFolderId: "f_parent_1",
    version: 3,
    updatedAtClientMs: 3000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    updatedAt: pastDate(400),
  }));

  // 2. Document: created WITHOUT folderId or driveFileId -> updated with driveFileId & reading progress
  const dRef = aliceDb.collection("users").doc(ALICE_UID).collection("documents").doc("d_opt_test");
  await assertSucceeds(dRef.set({
    userId: ALICE_UID,
    title: "Doc",
    contentHash: "a1b2c3d4e5f60718293a4b5c6d7e8f90",
    fileSizeBytes: 1234,
    pageCount: 10,
    lastReadPage: 0,
    lastZoomScale: 1.0,
    scrollMode: "VERTICAL_CONTINUOUS",
    rotationDegrees: 0,
    version: 1,
    updatedAtClientMs: 1000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    createdAt: created,
    updatedAt: created,
  }));
  await assertSucceeds(dRef.update({
    title: "Doc",
    pageCount: 10,
    driveFileId: "drive_abc_123",
    lastReadPage: 5,
    lastZoomScale: 1.2,
    scrollMode: "VERTICAL_CONTINUOUS",
    rotationDegrees: 0,
    version: 2,
    updatedAtClientMs: 2000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    updatedAt: pastDate(200),
  }));

  // 3. Annotation: freehand pen (no textContent/anchorText) updated & soft deleted
  const aRef = dRef.collection("annotations").doc("a_opt_test");
  await assertSucceeds(aRef.set({
    userId: ALICE_UID,
    documentId: "d_opt_test",
    pageIndex: 0,
    type: "FREEHAND_PEN",
    colorArgb: 4280166715,
    strokeWidthNorm: 0.0042,
    opacity: 1.0,
    payloadJson: '{"p":[[0.1,0.2,0.5],[0.3,0.4,0.6]]}',
    version: 1,
    updatedAtClientMs: 1000,
    updatedByDeviceId: "tablet_1",
    deleted: false,
    createdAt: created,
    updatedAt: created,
  }));
  await assertSucceeds(aRef.update({
    pageIndex: 0,
    type: "FREEHAND_PEN",
    colorArgb: 4280166715,
    strokeWidthNorm: 0.0042,
    opacity: 1.0,
    payloadJson: '{"p":[[0.1,0.2,0.5],[0.3,0.4,0.6]]}',
    version: 2,
    updatedAtClientMs: 2000,
    updatedByDeviceId: "tablet_1",
    deleted: true,
    updatedAt: pastDate(100),
  }));
});

test("upsertPreservingCreatedAt pattern: update on missing device triggers permission-denied then create succeeds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(8000);
  const devRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("devices")
    .doc("pixel_phone_1");

  // Mirror Kotlin upsertPreservingCreatedAt on non-existent document
  await assertFails(
    devRef.update({
      deviceName: "Pixel 9",
      platform: "Android",
      lastSyncMs: 1000,
      updatedAt: created,
    })
  );

  // Fallback set(createMap) succeeds
  await assertSucceeds(
    devRef.set({
      userId: ALICE_UID,
      deviceName: "Pixel 9",
      platform: "Android",
      lastSyncMs: 1000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Subsequent update succeeds preserving createdAt
  await assertSucceeds(
    devRef.update({
      deviceName: "Pixel 9 Pro",
      platform: "Android",
      lastSyncMs: 2000,
      updatedAt: pastDate(500),
    })
  );

  // Falling back to set(createMap) on an existing doc still fails because createdAt changed
  await assertFails(
    devRef.set({
      userId: ALICE_UID,
      deviceName: "Pixel 9 Pro",
      platform: "Android",
      lastSyncMs: 3000,
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );
});

test("PDF document thumbnailBase64: compact thumbnails allowed on create/update while oversized rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(8000);
  const docRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("documents")
    .doc("doc_with_thumb");

  await assertSucceeds(
    docRef.set({
      userId: ALICE_UID,
      title: "Illustrated Physics",
      contentHash: "0123456789abcdef0123456789abcdef",
      fileSizeBytes: 204800,
      pageCount: 25,
      lastReadPage: 0,
      lastZoomScale: 1.0,
      scrollMode: "VERTICAL_CONTINUOUS",
      rotationDegrees: 0,
      version: 1,
      updatedAtClientMs: 1000,
      updatedByDeviceId: "tablet_1",
      deleted: false,
      thumbnailBase64: "AAAA",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    docRef.update({
      thumbnailBase64: "BBBBCCCCDDDD",
      version: 2,
      updatedAtClientMs: 2000,
      updatedByDeviceId: "tablet_1",
      updatedAt: pastDate(500),
    })
  );

  await assertFails(
    docRef.update({
      thumbnailBase64: "A".repeat(40001),
      version: 3,
      updatedAtClientMs: 3000,
      updatedByDeviceId: "tablet_1",
      updatedAt: pastDate(200),
    })
  );
});

