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

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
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

test("Unauthenticated users are denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("memories").doc("m1").set({
      userId: ALICE_UID,
      content: "Unauthorized",
      pinned: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Owner can create, read, and partially update preferences; shadow keys & future timestamps rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences");

  await assertSucceeds(
    ref.set({
      userId: ALICE_UID,
      themeMode: "BLACK",
      activeOrbId: "cyber_cyan",
      selectedProvider: "Google Gemini",
      customBaseUrl: "",
      selectedVoice: "Aarav (Warm)",
      selectedEmotion: "Neutral",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(ref.get());
  await assertSucceeds(
    ref.update({
      themeMode: "WHITE",
      activeOrbId: "neon_violet",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    ref.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject invalid enum
  await assertFails(
    ref.update({
      themeMode: "PURPLE",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    ref.update({
      activeOrbId: "solar_gold",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Owner can manage memories; rejects extra id field and cross-user access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("memories");

  // Empty list allowed
  await assertSucceeds(col.get());

  await assertSucceeds(
    col.doc("mem_1").set({
      userId: ALICE_UID,
      content: "Creator: Vishal Sahani • App: SUNMIX AI",
      pinned: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Extra @DocumentId key must fail
  await assertFails(
    col.doc("mem_2").set({
      id: "mem_2",
      userId: ALICE_UID,
      content: "Bad key",
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Ghost field must fail
  await assertFails(
    col.doc("mem_3").set({
      userId: ALICE_UID,
      content: "Ghost",
      pinned: false,
      admin: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").delete());

  await assertSucceeds(col.doc("mem_1").delete());
});

test("Owner can create, list, and delete messages; rejects cross-user and role tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("messages");

  await assertSucceeds(
    col.doc("msg_1").set({
      userId: ALICE_UID,
      role: "USER",
      content: "Hello SUNMIX AI",
      providerLabel: "Google Gemini",
      emotionTag: "Neutral",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(col.orderBy("createdAt", "asc").get());

  // Role change on update must fail
  await assertFails(
    col.doc("msg_1").update({
      role: "AI",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user read/list/write denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("messages").doc("msg_2").set({
      userId: BOB_UID,
      role: "USER",
      content: "Spoof",
      providerLabel: "Google Gemini",
      emotionTag: "Neutral",
      createdAt: created,
      updatedAt: created,
    })
  );
});
