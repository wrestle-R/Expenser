function sortBalanceReconciliationHistory(alerts) {
  return alerts
    .map((alert) => ({ alert, time: new Date(alert.createdAt).getTime() }))
    .sort((left, right) => right.time - left.time)
    .map(({ alert }) => alert);
}

function getBalanceReconciliationStats(alerts) {
  return summarizeSortedBalanceHistory(sortBalanceReconciliationHistory(alerts));
}

function summarizeSortedBalanceHistory(history) {
  let pendingCount = 0;
  let appliedCount = 0;
  let keptCount = 0;
  let totalAbsoluteDifference = 0;
  const latest = history[0];

  for (const alert of history) {
    if (alert.status === "pending") pendingCount += 1;
    else if (alert.status === "applied") appliedCount += 1;
    else if (alert.status === "kept") keptCount += 1;

    totalAbsoluteDifference += Math.abs(Number(alert.difference));
  }

  return {
    totalCount: history.length,
    pendingCount,
    appliedCount,
    keptCount,
    totalAbsoluteDifference: Number(totalAbsoluteDifference.toFixed(2)),
    latestDifference: latest ? Number(latest.difference) : 0,
    latestCreatedAt: latest?.createdAt ?? null,
  };
}

exports.sortBalanceReconciliationHistory = sortBalanceReconciliationHistory;
exports.getBalanceReconciliationStats = getBalanceReconciliationStats;
exports.summarizeSortedBalanceHistory = summarizeSortedBalanceHistory;
