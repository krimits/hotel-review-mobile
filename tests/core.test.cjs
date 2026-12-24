// Core logic: rule-based analysis, recommendations, the plan and the demo state.
// Runs the page's script in Node without a DOM: `npm test`.
const test = require("node:test");
const assert = require("node:assert/strict");
const { loadCore, clone } = require("./helpers.cjs");

const core = loadCore();

test("the seed is the documented scenario and passes its own validation", () => {
  const data = core.seedState();
  assert.equal(core.PROPS.length, 10);
  assert.equal(data.reviews.length, 39);
  assert.equal(core.DEMO_DATE, "2026-10-22");
  assert.equal(core.STORAGE_KEY, "hostpulse.mock.v2");
  assert.deepEqual(
    clone(data.tasks.map((t) => [t.key, t.status])),
    [
      ["3:maintenance", "in_progress"],
      ["6:clean", "open"],
    ],
  );
  assert.equal(core.validStoredState(clone(data)), true);
});

test("stored state that does not match the schema is refused", () => {
  const data = core.seedState();
  const broken = [
    (d) => (d.schema = 1),
    (d) => (d.reviews[0].stars = 9),
    (d) => (d.reviews[1].id = d.reviews[0].id),
    (d) => (d.reviews[0].p = "nowhere"),
    (d) => (d.tasks[0].status = "lost"),
    (d) => (d.tasks[0].department = "Λογιστήριο"),
    (d) => (d.replies = []),
    (d) => (d.settings.weekly = "yes"),
  ];
  for (const breakIt of broken) {
    const copy = clone(data);
    breakIt(copy);
    assert.equal(core.validStoredState(copy), false, breakIt.toString());
  }
  assert.equal(core.validStoredState(null), false);
});

test("analysis separates pending, resolved, hypothetical and praise", () => {
  const cases = [
    ["The room was dirty but the staff were friendly.", "real_pending"],
    ["Ο κλιματισμός ήταν χαλασμένος, αλλά διορθώθηκε την ίδια μέρα.", "real_resolved"],
    ["Θα προτιμούσα μεγαλύτερο ψυγείο.", "hypothetical"],
    ["Υπέροχη διαμονή, πεντακάθαρο δωμάτιο.", "positive_comment"],
    ["asdf qwer", "insufficient"],
  ];
  for (const [text, triage] of cases) assert.equal(core.analyze(text).triage, triage, text);
  // Only a real, unresolved problem becomes pending work.
  assert.equal(core.analyze(cases[1][0]).pending.length, 0);
  assert.equal(core.analyze(cases[2][0]).pending.length, 0);
});

test("every issue quotes the review exactly", () => {
  const text = "Great location, but there was mold in the shower and the breakfast was cold.";
  const result = core.analyze(text);
  assert.ok(result.issues.length >= 1);
  for (const issue of result.issues) assert.ok(text.includes(issue.quote), issue.quote);
});

test("a positive review can still carry a pending complaint", () => {
  const result = core.analyze("Wonderful stay and lovely staff, but the WiFi is not working.");
  assert.equal(result.triage, "real_pending");
  assert.deepEqual(
    clone(result.pending.map((i) => i.category)),
    ["maintenance"],
  );
});

test("mould, leaks, hot water and air conditioning are marked urgent", () => {
  for (const text of ["There was mold in the shower.", "No hot water in the morning.", "The air conditioning is broken."]) {
    assert.ok(
      core.analyze(text).pending.some((i) => i.severity === 3),
      text,
    );
  }
  assert.ok(core.analyze("The breakfast was bad.").pending.every((i) => i.severity === 2));
});

test("recommendations are ranked by score and skip work already assigned", () => {
  const data = core.seedState();
  const recs = core.recommendations(data);
  assert.ok(recs.length > 0);
  for (let i = 1; i < recs.length; i++) assert.ok(recs[i - 1].score >= recs[i].score);
  const assigned = new Set(data.tasks.map((t) => t.key));
  assert.ok(recs.every((r) => !assigned.has(r.key)));
  // Every recommendation names a department and the quote behind it.
  assert.ok(recs.every((r) => r.department && r.quote && r.title));
});

test("the severity weight changes the order", () => {
  const data = core.seedState();
  const bySeverity = core.recommendations(data, "all", { severity: 5, recurrence: 1 });
  const byRecurrence = core.recommendations(data, "all", { severity: 1, recurrence: 5 });
  assert.notDeepEqual(
    bySeverity.slice(0, 5).map((r) => r.key),
    byRecurrence.slice(0, 5).map((r) => r.key),
  );
  assert.equal(bySeverity[0].severity, 3);
});

test("a property filter keeps only that property's recommendations", () => {
  const recs = core.recommendations(core.seedState(), "p1");
  assert.ok(recs.every((r) => r.property === "p1"));
});

test("the plan holds at most three actions within time and budget together", () => {
  const recs = core.recommendations(core.seedState());
  for (const limits of [
    { minutes: 120, budget: 150 },
    { minutes: 30, budget: 0 },
    { minutes: 480, budget: 1000 },
  ]) {
    const plan = core.buildPlan(recs, limits);
    assert.ok(plan.selected.length <= 3);
    assert.ok(plan.minutes <= limits.minutes && plan.budget <= limits.budget);
    assert.equal(plan.minutes, plan.selected.reduce((sum, a) => sum + a.effort, 0));
    assert.equal(plan.budget, plan.selected.reduce((sum, a) => sum + a.cost, 0));
  }
  assert.equal(core.buildPlan(recs, { minutes: 0, budget: 0 }).selected.length, 0);
});

test("an assignment needs a confirmed analysis and happens once", () => {
  const data = core.seedState();
  const action = core.recommendations(data)[0];
  assert.equal(data.checked[action.reviewId], undefined);
  assert.equal(core.approveAction(data, action), false);
  assert.equal(core.markReviewed(data, action.reviewId), true);
  assert.equal(core.approveAction(data, action), true);
  assert.equal(core.approveAction(data, action), false);
  assert.ok(!core.recommendations(data).some((r) => r.key === action.key));
  assert.equal(core.markReviewed(data, 99999), false);
});

test("tasks only move forward: open, in progress, done", () => {
  const data = core.seedState();
  const open = data.tasks.find((t) => t.status === "open");
  assert.equal(core.transitionTask(data, open.id, "in_progress"), true);
  assert.equal(core.transitionTask(data, open.id, "open"), false);
  assert.equal(core.transitionTask(data, open.id, "done"), true);
  assert.equal(core.transitionTask(data, open.id, "in_progress"), false);
  assert.equal(core.transitionTask(data, "no-such-task", "done"), false);
});

test("a review is done only when all its pending issues are done", () => {
  const data = core.seedState();
  const review = data.reviews.find((r) => r.id === 6);
  assert.equal(core.reviewStatus(data, review), "assigned");
  const task = data.tasks.find((t) => t.key === "6:clean");
  core.transitionTask(data, task.id, "done");
  const pending = core.analyze(review.text).pending.length;
  assert.equal(core.reviewStatus(data, review), pending === 1 ? "done" : "awaiting");
});

test("topic signals count each review once per topic and refuse other windows", () => {
  const data = core.seedState();
  const signals = core.topicSignals(data, "all", 30);
  assert.ok(signals.length > 0);
  for (const s of signals) {
    assert.equal(new Set(s.reviewIds).size, s.reviewIds.length);
    assert.equal(s.negativeCount, s.reviewIds.length);
    assert.ok(s.negativeRate > 0 && s.negativeRate <= 1);
    assert.ok(s.evidence.every((item) => s.reviewIds.includes(item.reviewId)));
  }
  assert.equal(core.topicSignals(data, "all", 9).length, 0);
});

test("sources, languages and external ids are stable", () => {
  const data = core.seedState();
  const counts = core.sourceCounts(data);
  assert.equal(counts.reduce((sum, c) => sum + c.count, 0), data.reviews.length);
  assert.equal(core.languageOf({ text: "Πολύ καλό" }), "el");
  assert.equal(core.languageOf({ text: "Very good" }), "en");
  assert.equal(core.languageOf({ text: "12345" }), "und");
  assert.equal(core.externalIdOf({ id: 7, text: "" }), `${core.sourceOf({ id: 7 })}-demo-0007`);
});


test("v2 report data filters reviews and includes KPIs, patterns and prioritized actions", () => {
  const data = core.seedState();
  const full = core.buildReportData(data, { property: "all", days: "all" });
  assert.equal(full.kpis.total, data.reviews.length);
  assert.ok(full.kpis.averageStars > 1 && full.kpis.averageStars <= 5);
  assert.ok(full.signals.length > 0);
  assert.ok(full.recommendations.length > 0);
  assert.equal(full.rows.length, data.reviews.length);

  const pendingOnly = core.buildReportData(data, { property: "p1", onlyPending: true });
  assert.ok(pendingOnly.rows.every((r) => r.propertyId === "p1"));
  assert.ok(pendingOnly.rows.every((r) => r.status !== "done" && r.status !== "no_action"));
});

test("v2 xlsx generator produces a valid 3-sheet OOXML zip with Greek UTF-8 content", () => {
  const data = core.seedState();
  const report = core.buildReportData(data, { property: "all", days: "all" });
  const bytes = core.buildXlsxBytes(report);
  assert.ok(ArrayBuffer.isView(bytes));
  assert.ok(bytes.length > 4000);
  // ZIP local file header signature PK\x03\x04
  assert.equal(bytes[0], 0x50);
  assert.equal(bytes[1], 0x4b);
  assert.equal(bytes[2], 0x03);
  assert.equal(bytes[3], 0x04);
  const text = Buffer.from(bytes).toString("utf8");
  assert.ok(text.includes("[Content_Types].xml"));
  assert.ok(text.includes("xl/workbook.xml"));
  assert.ok(text.includes("xl/worksheets/sheet1.xml"));
  assert.ok(text.includes("xl/worksheets/sheet2.xml"));
  assert.ok(text.includes("xl/worksheets/sheet3.xml"));
  assert.ok(text.includes("Συνοπτικά KPIs"));
  assert.ok(text.includes("Μοτίβα &amp; Ενέργειες"));
  assert.ok(text.includes("Αναλυτικές Κριτικές"));
});

test("v2 printable PDF HTML and team summary text include core KPIs and actions", () => {
  const data = core.seedState();
  const report = core.buildReportData(data, { property: "all", days: 30 });
  const htmlDoc = core.buildPrintableReportHTML(report);
  assert.ok(htmlDoc.includes("ΑΝΑΦΟΡΑ ΑΠΟΔΟΣΗΣ"));
  assert.ok(htmlDoc.includes("Προτεραιοποιημένες προτάσεις ενεργειών"));
  assert.ok(htmlDoc.includes("τελευταίες 30 μέρες"));
  if (report.recommendations.length > 8) {
    assert.ok(htmlDoc.includes(`Εμφανίζονται οι 8 κορυφαίες από ${report.recommendations.length}`));
  }
  const summary = core.buildReportSummaryText(report);
  assert.ok(summary.includes("ΑΝΑΦΟΡΑ ΑΠΟΔΟΣΗΣ HOSTPULSE"));
  assert.ok(summary.includes("ΠΡΟΤΕΡΑΙΟΠΟΙΗΜΕΝΕΣ ΠΡΟΤΑΣΕΙΣ ΕΝΕΡΓΕΙΩΝ"));
});

test("Greek prefix false-positive guards prevent praise words from creating complaints", () => {
  const res = core.analyze(
    "Όπως ακριβώς στις φωτογραφίες! Υπέροχο δωμάτιο, κρυμμένος παράδεισος, θα έρθουμε πάλι αργότερα!",
  );
  assert.equal(res.triage, "positive_comment");
  assert.equal(res.pending.length, 0);
  assert.ok(!res.aspects.some((a) => a.key === "value"));
});

test("v2 xlsx Sheet 2 recommendations banner matches the 9-column header width", () => {
  const data = core.seedState();
  const report = core.buildReportData(data, { property: "all", days: "all" });
  const sheets = core.buildXlsxSheets(report);
  const sheet2 = sheets[1];
  const recsBannerIdx = sheet2.rows.findIndex(
    (row) => row[0] && String(row[0].v).startsWith("ΠΡΟΤΕΡΑΙΟΠΟΙΗΜΕΝΕΣ ΠΡΟΤΑΣΕΙΣ ΕΝΕΡΓΕΙΩΝ"),
  );
  assert.ok(recsBannerIdx >= 0);
  assert.equal(sheet2.rows[recsBannerIdx].length, sheet2.rows[recsBannerIdx + 1].length);
  assert.equal(sheet2.rows[recsBannerIdx].length, 9);
});

test("critical alerts detect low ratings, overdue assigned tasks, threshold changes and dismissal", () => {
  const data = core.seedState();
  const alerts48 = core.computeAlerts(data, "all", { lowRatingMax: 2, overdueHours: 48 });
  assert.ok(alerts48.some((a) => a.kind === "overdue_task"));
  assert.ok(alerts48.some((a) => a.kind === "low_rating"));
  const overdue48 = alerts48.filter((a) => a.kind === "overdue_task");
  assert.equal(overdue48.length, 2);

  // Raising SLA overdue threshold to 72h leaves only the 72h-old task overdue
  const alerts72 = core.computeAlerts(data, "all", { lowRatingMax: 2, overdueHours: 72 });
  assert.equal(alerts72.filter((a) => a.kind === "overdue_task").length, 1);

  // Dismissing & restoring an alert works cleanly
  const firstId = alerts48[0].id;
  assert.equal(core.dismissAlert(data, firstId), true);
  assert.ok(!core.computeAlerts(data, "all", { lowRatingMax: 2, overdueHours: 48 }).some((a) => a.id === firstId));
  core.restoreDismissedAlerts(data);
  assert.ok(core.computeAlerts(data, "all", { lowRatingMax: 2, overdueHours: 48 }).some((a) => a.id === firstId));
});

test("assigned tasks support inter-department internal notes with schema validation", () => {
  const data = core.seedState();
  const task = data.tasks[0];
  assert.ok(Array.isArray(task.notes) && task.notes.length >= 1);
  const beforeCount = task.notes.length;

  const added = core.addTaskNote(data, task.id, {
    fromDept: "Συντήρηση",
    toDept: "Υποδοχή",
    text: "Παραδόθηκε το ανταλλακτικό, ολοκλήρωση επισκευής σήμερα στις 14:00.",
  });
  assert.ok(added);
  assert.equal(added.fromDept, "Συντήρηση");
  assert.equal(added.toDept, "Υποδοχή");
  assert.equal(task.notes.length, beforeCount + 1);
  assert.equal(core.addTaskNote(data, task.id, { fromDept: "Συντήρηση", toDept: "Υποδοχή", text: "   " }), null);
  assert.equal(core.validStoredState(clone(data)), true);
});

test("search matches Greek property locations (e.g. Μύκονος), sources and departments", () => {
  const data = core.seedState();
  const mykonos = data.reviews.filter((r) => core.reviewMatchesQuery(r, "μύκονος"));
  const mykonosNoAccent = data.reviews.filter((r) => core.reviewMatchesQuery(r, "μυκονος"));
  assert.ok(mykonos.length > 0);
  assert.equal(mykonos.length, mykonosNoAccent.length);
  assert.ok(mykonos.every((r) => r.p === "p1"));

  const booking = data.reviews.filter((r) => core.reviewMatchesQuery(r, "booking"));
  assert.ok(booking.length > 0);
  assert.ok(booking.every((r) => core.sourceOf(r) === "booking"));
});

test("same-category urgent clauses upgrade severity and preserve Greek ό,τι and negations", () => {
  const data = core.seedState();
  const review6 = data.reviews.find((r) => r.id === 6);
  const analysis6 = core.analyze(review6.text);
  const cleanIssue = analysis6.pending.find((i) => i.category === "clean");
  assert.ok(cleanIssue);
  assert.equal(cleanIssue.severity, 3);
  assert.match(cleanIssue.quote, /μούχλα/);

  const oti = core.analyze("Είναι πανάκριβο για ό,τι προσφέρει.");
  assert.ok(oti.pending.some((i) => i.quote.includes("ό,τι")));

  const negatedNoise = core.analyze("Πολύ όμορφη διαμονή, καθόλου θόρυβος το βράδυ.");
  assert.equal(negatedNoise.pending.length, 0);
});

test("bilingual reply drafts support Greek and English with personalized manager signature", () => {
  const data = core.seedState();
  const review = data.reviews[0];
  const profile = core.normalizeProfile({
    managerName: "Νίκος Παπαδόπουλος",
    roleTitle: "Γενικός Διευθυντής",
    groupName: "Cyclades Collection",
    replyTone: "formal",
  });
  assert.equal(core.profileInitials(profile), "ΝΠ");

  const draftEn = core.draftReplyText(review, { lang: "en", tone: "formal", profile });
  assert.match(draftEn, /Dear /);
  assert.match(draftEn, /Νίκος Παπαδόπουλος/);

  const draftEl = core.draftReplyText(review, { lang: "el", tone: "warm", profile });
  assert.match(draftEl, /ευχαριστούμε/i);
  assert.match(draftEl, /Νίκος Παπαδόπουλος/);
});

test("dismissing low-rating alert reveals urgent unassigned alert, toggles filter categories, and caps dismissed list", () => {
  const data = core.seedState();
  // Review 26 is 2 stars with an urgent unassigned AC complaint
  const initial = core.computeAlerts(data, "all", data.alertRules);
  assert.ok(initial.some((a) => a.id === "low_rating:26"));
  assert.ok(!initial.some((a) => a.id === "urgent:26"));

  core.dismissAlert(data, "low_rating:26");
  const afterDismiss = core.computeAlerts(data, "all", data.alertRules);
  assert.ok(afterDismiss.some((a) => a.id === "urgent:26"));

  const noOverdue = core.computeAlerts(data, "all", { ...data.alertRules, enableOverdue: false });
  assert.ok(!noOverdue.some((a) => a.kind === "overdue_task"));

  for (let i = 0; i < 225; i++) core.dismissAlert(data, `synthetic:${i}`);
  assert.ok(data.dismissedAlerts.length <= 200);
  assert.equal(core.validStoredState(clone(data)), true);
});

test("xlsx generator sanitizes lone UTF-16 surrogates, guards formula prefixes, and merges banners", () => {
  assert.equal(core.escapeXml("Emoji 🏨 & lone \ud83d end\uffff"), "Emoji 🏨 &amp; lone \ufffd end");
  const data = core.seedState();
  data.reviews[0].guest = "=CMD|' /C calc'!A0";
  data.reviews[0].text = "+Dangerous formula text with lone \ud83d surrogate";
  const report = core.buildReportData(data, { property: "p1", days: "all" });
  const bytes = core.buildXlsxBytes(report);
  const xmlText = Buffer.from(bytes).toString("utf8");
  assert.ok(xmlText.includes("<mergeCells"));
  assert.ok(xmlText.includes("&apos;=CMD|"));
  assert.ok(!xmlText.includes("\uffff"));
});


test("web and Android share these analysis cases", () => {
  for (const c of require("./analysis_cases.json")) {
    const r = core.analyze(c.text);
    assert.deepEqual(clone(r.pending.map((i) => [i.category, i.severity])), c.pending, c.text);
    if (c.triage) assert.equal(r.triage, c.triage, c.text);
  }
});

test("a complaint without a topic is kept for a person to check, not sent to reception", () => {
  assert.deepEqual(clone(core.analyze("Παλιό.").needsReview), ["Παλιό."]);
  assert.deepEqual(clone(core.analyze("The room was dirty. Terrible.").needsReview), ["Terrible."]);
  assert.deepEqual(clone(core.analyze("The room was dirty.").needsReview), []);
});

test("every recommendation counts at least its own review", () => {
  const recs = core.recommendations(core.seedState());
  assert.ok(recs.every((r) => r.recurrence >= 1));
});

test("the embedded model is the trained one, and Android ships the same file", () => {
  const fs = require("node:fs"), path = require("node:path");
  const root = path.join(__dirname, "..");
  const trained = JSON.parse(fs.readFileSync(path.join(root, "ml/model/knn_model.json"), "utf8"));
  assert.deepEqual(clone(core.KNN_MODEL), trained);
  assert.deepEqual(
    JSON.parse(fs.readFileSync(path.join(root, "android-app/app/src/main/assets/knn_model.json"), "utf8")),
    trained,
  );
  for (const p of core.PROPS) assert.equal(trained.properties[p.id].price_tier, p.price, p.id);
});

test("50 golden cases: same neighbours, order and scores as Python", () => {
  const golden = require("../ml/model/golden_cases.json");
  assert.equal(golden.length, 50);
  for (const g of golden) {
    const r = core.knnRecommend(g.category, g.profile);
    assert.deepEqual(clone(r.neighbours.map((n) => [n.index, n.weight])), g.neighbours);
    const top = clone(r.actions.slice(0, 5));
    assert.deepEqual(top.map((a) => [a.id, a.votes]), g.top5.map((t) => [t[0], t[2]]));
    top.forEach((a, i) => assert.ok(Math.abs(a.probability - g.top5[i][1]) < 1e-9));
  }
});

const firstFor = (data, id, category) => {
  const review = data.reviews.find((r) => r.id === id);
  const issue = core.analyze(review.text).pending.find((i) => i.category === category);
  return core.recommendationFor(data, review, issue);
};

test("a recommendation carries five different options, best first", () => {
  for (const rec of core.recommendations(core.seedState())) {
    assert.equal(rec.options.length, 5);
    assert.equal(new Set(rec.options.map((o) => o.actionId)).size, 5);
    assert.equal(rec.actionId, rec.options[0].actionId);
    for (let i = 1; i < 5; i++) assert.ok(rec.options[i - 1].probability >= rec.options[i].probability);
  }
});

test("guest presence and the manager's goal change the ranking", () => {
  const data = core.seedState();
  const order = () => firstFor(data, 39, "maintenance").options.map((o) => o.actionId).join();
  const before = order();
  data.reviews.find((r) => r.id === 39).guestPresent = true;
  const guest = order();
  assert.notEqual(guest, before);
  data.profile.managerGoal = "fast";
  assert.notEqual(order(), guest);
});

test("«Δεν ταιριάζει» brings the next option, is stored, and can be undone", () => {
  const data = core.seedState();
  const rec = firstFor(data, 39, "maintenance");
  assert.equal(core.rejectAction(data, rec, rec.actionId), true);
  const next = firstFor(data, 39, "maintenance");
  assert.equal(next.actionId, rec.options[1].actionId);
  assert.ok(!next.options.some((o) => o.actionId === rec.actionId));
  assert.equal(core.validStoredState(clone(data)), true);
  let current = next;
  while (core.rejectAction(data, current, current.actionId)) current = firstFor(data, 39, "maintenance");
  assert.equal(current.options.length, 1);
  assert.equal(core.restoreRejected(data, rec.key), true);
  assert.equal(firstFor(data, 39, "maintenance").actionId, rec.actionId);
  assert.equal(data.decisions.length, 0);
});

test("own decisions vote as new neighbours for similar incidents", () => {
  const profile = [3, 2, 1, 0, 2, 1, 1, 0];
  const base = core.knnRecommend("maintenance", profile).actions;
  const target = base[0].id;
  const decisions = Array.from({ length: 10 }, (_, i) => ({
    key: `x${i}`, category: "maintenance", profile, votes: { [target]: 0 },
  }));
  const after = core.knnRecommend("maintenance", profile, decisions);
  assert.equal(after.neighbours.filter((n) => n.own).length, 10);
  assert.ok(after.actions.find((a) => a.id === target).probability < base[0].probability);
});

test("approving another option assigns exactly that option and records it", () => {
  const data = core.seedState();
  const rec = firstFor(data, 39, "maintenance");
  core.markReviewed(data, 39);
  const chosen = core.applyOption(rec, rec.options[2].actionId);
  assert.equal(core.approveAction(data, chosen), true);
  const task = data.tasks.at(-1);
  assert.equal(task.title, rec.options[2].title);
  assert.equal(task.options, undefined);
  assert.deepEqual(clone(data.decisions[0].votes), { [chosen.actionId]: 1 });
  assert.equal(core.validStoredState(clone(data)), true);
});

test("the plan swaps to a later option when the first does not fit", () => {
  const option = (actionId, effort, cost, probability) => ({ actionId, title: actionId, effort, cost, probability });
  const candidate = (...options) => ({ key: options[0].actionId, options, ...options[0] });
  const plan = core.buildPlan(
    [candidate(option("big", 90, 120, 0.9), option("unlikely", 5, 0, 0.3), option("small", 20, 0, 0.7))],
    { minutes: 30, budget: 25 },
  );
  assert.deepEqual(clone(plan.selected.map((a) => [a.title, a.replacedFirst])), [["small", true]]);
});

test("data saved by the previous version still loads", () => {
  const old = clone(core.seedState());
  delete old.decisions;
  delete old.planSettings;
  delete old.profile.managerGoal;
  old.tasks.forEach((t) => ["actionId", "probability", "votes", "approvals"].forEach((k) => delete t[k]));
  assert.equal(core.validStoredState(old), true);
  assert.equal(core.normalizeProfile(old.profile).managerGoal, "lasting");
  const bad = clone(core.seedState());
  bad.decisions = [{ key: "1:clean", category: "clean", profile: [1], votes: {} }];
  assert.equal(core.validStoredState(bad), false);
});

test("step 4 web regressions: groupName formula guard, unresolved, Greek stems, decimal comma, iso date, roleTitle, EN greeting", () => {
  // 1. unresolved must never match resolved
  const unres = core.analyze("The WiFi issue is unresolved.");
  assert.equal(unres.triage, "real_pending");
  assert.equal(unres.pending.length, 1);
  assert.equal(unres.pending[0].resolved, false);

  const notRepaired = core.analyze("Ο κλιματισμός ήταν χαλασμένος, αλλά δεν αποκαταστάθηκε.");
  assert.equal(notRepaired.triage, "real_pending");

  // 2. Greek positive stem false positives («Καλαμπάκα», «οκτώ», «Τελείωσε», «καθαριότητα»)
  assert.equal(core.analyze("Καλαμπάκα.").signalCount, 0);
  assert.equal(core.analyze("οκτώ").signalCount, 0);
  const ranOut = core.analyze("Τελείωσε το ζεστό νερό.");
  assert.ok(ranOut.pending.length >= 1);
  assert.equal(ranOut.aspects.find((a) => a.key === "maintenance")?.sentiment, "negative");
  const badClean = core.analyze("Απαράδεκτη καθαριότητα.");
  assert.equal(badClean.aspects.find((a) => a.key === "clean")?.sentiment, "negative");

  // 3. Decimal comma stays intact
  const dec = core.analyze("Room rating 3,5 was poor.");
  assert.ok(dec.pending.length === 1 && dec.pending[0].quote.includes("3,5"));

  // 4. Calendar date validation & profile <= 80 chars
  const badDate = clone(core.seedState());
  badDate.reviews[0].date = "2026-99-99";
  assert.equal(core.validStoredState(badDate), false);
  const badProf = clone(core.seedState());
  badProf.profile = { managerName: "A".repeat(81), roleTitle: "Mgr", groupName: "Grp", replyTone: "warm", managerGoal: "lasting" };
  assert.equal(core.validStoredState(badProf), false);

  // 5. groupName formula injection is escaped in Sheet 1, and managerName + roleTitle appear in reports
  const data = core.seedState();
  data.profile = core.normalizeProfile({
    managerName: "Μαρία Κ.",
    roleTitle: "Operations Lead",
    groupName: "=CMD|calc!A0",
    replyTone: "warm",
  });
  const report = core.buildReportData(data, { property: "all", days: 60, source: "all", sentiment: "all" });
  const sheets = core.buildXlsxSheets(report);
  assert.ok(String(sheets[0].rows[2][2].v).startsWith("'=CMD|"), sheets[0].rows[2][2].v);
  const flatSheet1 = sheets[0].rows.flat().map((c) => c.v).join(" ");
  assert.match(flatSheet1, /Μαρία Κ\./);
  assert.match(flatSheet1, /Operations Lead/);
  assert.match(core.buildPrintableReportHTML(report), /Operations Lead/);
  assert.match(core.buildReportSummaryText(report), /Operations Lead/);

  // 6. English reply draft avoids inserting Greek first name into "Dear ..."
  const enDraft = core.draftReplyText(data.reviews[0], { lang: "en", tone: "formal", profile: data.profile });
  assert.match(enDraft, /^Dear Guest,/);
});
