const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-callshie-e41dd477-930a-4162-b6ec-97cbd9ad2448";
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

test("Unauthenticated user: cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("blocked_numbers").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("screening_logs").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("spam_reports").get());
  await assertFails(db.collection("caller_directory").doc("18005550199").get());
  await assertFails(db.collection("caller_directory").where("reporterId", "==", ALICE_UID).get());
});

test("User profile: owner can create/read/update advanced filter prefs, cannot list or inject ghost fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const now = new Date();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      autoBlockSpamCalls: true,
      autoBlockSpamMessages: true,
      blockAllUnknownCallers: false,
      blockedPrefixes: ["1800", "1900"],
      spamThreshold: 70,
      callsScreenedCount: 0,
      spamBlockedCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Sharma",
      email: "alice@example.com",
      phoneNumber: "+91 98765 43210",
      countryCode: "+91",
      countryIso: "IN",
      onboardingCompleted: true,
      phoneVerified: true,
      twoStepEnabled: true,
      blockAllUnknownCallers: true,
      blockedPrefixes: ["1800", "1888", "140"],
      spamThreshold: 80,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      phoneVerified: "yes",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      countryCode: "+123456789012345",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Blocked numbers: owner CRUD succeeds, cross-user access fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const now = new Date();

  const aliceRef = aliceDb.collection("users").doc(ALICE_UID).collection("blocked_numbers").doc("18005550101");
  await assertSucceeds(
    aliceRef.set({
      userId: ALICE_UID,
      normalizedNumber: "18005550101",
      displayNumber: "+1 800-555-0101",
      label: "Fake Bank Support",
      reason: "Phishing",
      blockCalls: true,
      blockMessages: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("blocked_numbers").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("blocked_numbers").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("blocked_numbers").doc("18005550101").get());
});

test("Screening logs & Spam reports: owner create/list/delete succeed, immutable on update, isolated per user", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const now = new Date();

  const logRef = aliceDb.collection("users").doc(ALICE_UID).collection("screening_logs").doc("log_1");
  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      normalizedNumber: "18885550199",
      displayNumber: "+1 888-555-0199",
      callerName: "Warranty Robocall",
      eventType: "blocked_call",
      category: "robocall",
      messagePreview: "",
      riskScore: 92,
      stirVerification: "failed",
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("screening_logs").doc("log_out_1").set({
      userId: ALICE_UID,
      normalizedNumber: "18005550120",
      displayNumber: "+1 800-555-0120",
      callerName: "Acme Support",
      eventType: "outgoing_identified",
      category: "verified",
      messagePreview: "Outgoing call",
      riskScore: 5,
      stirVerification: "unverified",
      createdAt: now,
    })
  );

  const reportRef = aliceDb.collection("users").doc(ALICE_UID).collection("spam_reports").doc("rep_1");
  await assertSucceeds(
    reportRef.set({
      userId: ALICE_UID,
      normalizedNumber: "18885550199",
      displayNumber: "+1 888-555-0199",
      callerName: "Warranty Robocall",
      category: "robocall",
      reason: "Automated recording asking for vehicle VIN",
      source: "call",
      createdAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("spam_reports").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("spam_reports").get());
  await assertFails(reportRef.update({ reason: "Tampered" }));
  await assertFails(logRef.update({ riskScore: 10 }));
});

test("Caller directory: authenticated get by ID, scoped list, community spam vote + reason update allowed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  const now = new Date();

  const entryRef = aliceDb.collection("caller_directory").doc("18005550199");
  await assertSucceeds(
    entryRef.set({
      reporterId: ALICE_UID,
      normalizedNumber: "18005550199",
      displayNumber: "+1 800-555-0199",
      callerName: "IRS Tax Scam",
      category: "scam",
      lastReportReason: "Threatened arrest for unpaid taxes",
      spamReports: 1,
      safeReports: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(bobDb.collection("caller_directory").doc("18005550199").get());
  await assertFails(bobDb.collection("caller_directory").get());
  await assertSucceeds(aliceDb.collection("caller_directory").where("reporterId", "==", ALICE_UID).get());

  await assertSucceeds(
    bobDb.collection("caller_directory").doc("18005550199").update({
      spamReports: 2,
      lastReportReason: "Asked for gift card payment",
      updatedAt: new Date(),
    })
  );

  await assertFails(
    bobDb.collection("caller_directory").doc("18005550199").update({
      callerName: "Hijacked Name",
      updatedAt: new Date(),
    })
  );
  await assertFails(bobDb.collection("caller_directory").doc("18005550199").delete());
});
