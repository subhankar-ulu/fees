const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";

const ADMIN_1_UID = "admin_1_uid";
const ADMIN_1_EMAIL = "admin-one@example.invalid";
const ADMIN_2_UID = "admin_2_uid";
const ADMIN_2_EMAIL = "admin-two@example.invalid";

const TEACHER_A_UID = "teacher_a_uid";
const TEACHER_A_EMAIL = "teacher.a@example.com";
const TEACHER_B_UID = "teacher_b_uid";
const TEACHER_B_EMAIL = "teacher.b@example.com";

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

function authCtx(uid, email, verified = true) {
  return testEnv.authenticatedContext(uid, {
    email: email,
    email_verified: verified,
  });
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("teachers").doc(TEACHER_A_UID).get());
  await assertFails(unauthDb.collection("approved_emails").doc(TEACHER_A_EMAIL).get());
  await assertFails(
    unauthDb.collection("teachers").doc(TEACHER_A_UID).collection("students").get()
  );
  await assertFails(
    unauthDb.collection("teachers").doc(TEACHER_A_UID).collection("payments").get()
  );
});

test("Teacher can create own PENDING profile, update settings, but cannot self-approve or add ghost fields", async () => {
  const teacherDb = authCtx(TEACHER_A_UID, TEACHER_A_EMAIL, false).firestore();
  const now = new Date(Date.now() - 1000);

  // Cannot self-approve on creation without approval record
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).set({
      uid: TEACHER_A_UID,
      email: TEACHER_A_EMAIL,
      name: "Ananya Sen",
      mobile: "09876543210",
      centreName: "Vidya Mandir",
      currencySymbol: "₹",
      defaultMonthlyFee: 500,
      monthlyDueDay: 10,
      language: "bn",
      status: "APPROVED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid PENDING profile creation succeeds (defaultMonthlyFee: 0 is valid)
  await assertSucceeds(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).set({
      uid: TEACHER_A_UID,
      email: TEACHER_A_EMAIL,
      name: "Ananya Sen",
      mobile: "09876543210",
      centreName: "Vidya Mandir",
      address: "Kolkata",
      currencySymbol: "₹",
      defaultMonthlyFee: 0,
      monthlyDueDay: 10,
      language: "bn",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Permitted settings update succeeds
  await assertSucceeds(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).update({
      centreName: "Vidya Mandir Coaching",
      defaultMonthlyFee: 500,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cannot self-approve via update
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).update({
      status: "APPROVED",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow update with ghost field fails
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).update({
      centreName: "Hacked",
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Only the two verified administrators can manage approvals; email spoofing with unverified admin email fails", async () => {
  const spoofAdminDb = authCtx(ADMIN_1_UID, ADMIN_1_EMAIL, false).firestore();
  const realAdminDb = authCtx(ADMIN_1_UID, ADMIN_1_EMAIL, true).firestore();
  const admin2Db = authCtx(ADMIN_2_UID, ADMIN_2_EMAIL, true).firestore();
  const teacherDb = authCtx(TEACHER_A_UID, TEACHER_A_EMAIL, true).firestore();
  const now = new Date(Date.now() - 2000);

  // Unverified admin email cannot create approval record
  await assertFails(
    spoofAdminDb.collection("approved_emails").doc(TEACHER_A_EMAIL).set({
      email: TEACHER_A_EMAIL,
      status: "APPROVED",
      updatedBy: ADMIN_1_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Regular verified teacher cannot approve anyone
  await assertFails(
    teacherDb.collection("approved_emails").doc(TEACHER_A_EMAIL).set({
      email: TEACHER_A_EMAIL,
      status: "APPROVED",
      updatedBy: TEACHER_A_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Verified Admin 1 pre-approves Teacher A
  await assertSucceeds(
    realAdminDb.collection("approved_emails").doc(TEACHER_A_EMAIL).set({
      email: TEACHER_A_EMAIL,
      status: "APPROVED",
      updatedBy: ADMIN_1_EMAIL,
      note: "Pre-approved tuition teacher",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Verified Admin 2 can list approved_emails
  await assertSucceeds(admin2Db.collection("approved_emails").get());

  // Protected admin accounts cannot be revoked or rejected
  await assertFails(
    realAdminDb.collection("approved_emails").doc(ADMIN_2_EMAIL).set({
      email: ADMIN_2_EMAIL,
      status: "REVOKED",
      updatedBy: ADMIN_1_EMAIL,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Atomic approval & revocation by Admin updates both approved_emails and teachers/{uid}", async () => {
  const teacherDb = authCtx(TEACHER_A_UID, TEACHER_A_EMAIL, true).firestore();
  const adminDb = authCtx(ADMIN_1_UID, ADMIN_1_EMAIL, true).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).set({
      uid: TEACHER_A_UID,
      email: TEACHER_A_EMAIL,
      name: "Teacher A",
      mobile: "9999999999",
      centreName: "Centre A",
      currencySymbol: "₹",
      defaultMonthlyFee: 500,
      monthlyDueDay: 5,
      language: "en",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Unapproved teacher cannot create students or payments
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).collection("students").doc("stu_1").set({
      teacherUid: TEACHER_A_UID,
      name: "Rohan Das",
      rollNumber: "001",
      className: "10",
      batch: "Morning",
      guardianPhone: "09811122233",
      monthlyFee: 500,
      admissionDate: "2026-11-01",
      admissionMonth: "2026-11",
      active: true,
      feeHistory: "2026-11:500",
      statusHistory: "2026-11:ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Admin atomically approves teacher profile + approved_emails
  const batchApprove = adminDb.batch();
  batchApprove.set(adminDb.collection("approved_emails").doc(TEACHER_A_EMAIL), {
    email: TEACHER_A_EMAIL,
    status: "APPROVED",
    updatedBy: ADMIN_1_EMAIL,
    createdAt: new Date(Date.now() - 1000),
    updatedAt: new Date(Date.now() - 1000),
  });
  batchApprove.update(adminDb.collection("teachers").doc(TEACHER_A_UID), {
    status: "APPROVED",
    updatedAt: new Date(Date.now() - 1000),
  });
  await assertSucceeds(batchApprove.commit());

  // Now approved teacher can add a student and record a payment
  await assertSucceeds(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).collection("students").doc("stu_1").set({
      teacherUid: TEACHER_A_UID,
      name: "Rohan Das",
      rollNumber: "001",
      className: "10",
      batch: "Morning",
      guardianPhone: "09811122233",
      monthlyFee: 500,
      admissionDate: "2026-11-01",
      admissionMonth: "2026-11",
      active: true,
      feeHistory: "2026-11:500",
      statusHistory: "2026-11:ACTIVE",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).collection("payments").doc("req_1001").set({
      teacherUid: TEACHER_A_UID,
      requestId: "req_1001",
      studentId: "stu_1",
      studentNameSnapshot: "Rohan Das",
      studentRollSnapshot: "001",
      billingMonth: "2026-11",
      amount: 200,
      paymentDate: "2026-11-15",
      mode: "CASH",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Admin revokes Teacher A atomically
  const batchRevoke = adminDb.batch();
  batchRevoke.update(adminDb.collection("approved_emails").doc(TEACHER_A_EMAIL), {
    status: "REVOKED",
    updatedBy: ADMIN_1_EMAIL,
    updatedAt: new Date(Date.now() - 500),
  });
  batchRevoke.update(adminDb.collection("teachers").doc(TEACHER_A_UID), {
    status: "REVOKED",
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(batchRevoke.commit());

  // Revoked teacher immediately loses read and write access to students & payments
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).collection("students").get()
  );
  await assertFails(
    teacherDb.collection("teachers").doc(TEACHER_A_UID).collection("payments").get()
  );
});

test("Two approved teachers cannot access each other's workspace, students, or payments", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const t = new Date(Date.now() - 10000);
    await db.collection("approved_emails").doc(TEACHER_A_EMAIL).set({
      email: TEACHER_A_EMAIL,
      status: "APPROVED",
      updatedBy: ADMIN_1_EMAIL,
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("approved_emails").doc(TEACHER_B_EMAIL).set({
      email: TEACHER_B_EMAIL,
      status: "APPROVED",
      updatedBy: ADMIN_1_EMAIL,
      createdAt: t,
      updatedAt: t,
    });
    await db.collection("teachers").doc(TEACHER_A_UID).collection("students").doc("stu_a").set({
      teacherUid: TEACHER_A_UID,
      name: "Student A",
      rollNumber: "01",
      className: "9",
      batch: "A",
      guardianPhone: "09000000001",
      monthlyFee: 0,
      admissionDate: "2026-10-01",
      admissionMonth: "2026-10",
      active: true,
      feeHistory: "2026-10:0",
      statusHistory: "2026-10:ACTIVE",
      createdAt: t,
      updatedAt: t,
    });
  });

  const teacherBDb = authCtx(TEACHER_B_UID, TEACHER_B_EMAIL, true).firestore();
  await assertFails(
    teacherBDb.collection("teachers").doc(TEACHER_A_UID).get()
  );
  await assertFails(
    teacherBDb.collection("teachers").doc(TEACHER_A_UID).collection("students").doc("stu_a").get()
  );
  await assertFails(
    teacherBDb.collection("teachers").doc(TEACHER_A_UID).collection("students").get()
  );
  await assertFails(
    teacherBDb.collection("teachers").doc(TEACHER_A_UID).collection("payments").get()
  );
});
