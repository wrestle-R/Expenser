// Keep the common whole-rupee path free of Intl startup. Leave all rounding
// and special values (including negative zero) to the native formatter.
let numbers;

export function formatTransactionAmount(amount) {
  if (!Number.isSafeInteger(amount) || Object.is(amount, -0)) {
    numbers ??= new Intl.NumberFormat("en-IN");
    return numbers.format(amount);
  }

  const digits = String(Math.abs(amount));
  let start = digits.length - 3;
  if (start <= 0) return String(amount);

  let grouped = digits.slice(start);
  while (start > 0) {
    grouped = digits.slice(Math.max(0, start - 2), start) + "," + grouped;
    start -= 2;
  }
  return amount < 0 ? "-" + grouped : grouped;
}

const months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sept", "Oct", "Nov", "Dec"];

export function formatTransactionDate(date, includeYear) {
  const year = date.getFullYear();
  // Preserve Intl's era handling and RangeError for invalid dates.
  if (!(year > 0)) {
    return new Intl.DateTimeFormat("en-IN", {
      day: "numeric",
      month: "short",
      year: includeYear ? "numeric" : undefined,
    }).format(date);
  }

  const dayMonth = date.getDate() + " " + months[date.getMonth()];
  return includeYear ? dayMonth + " " + year : dayMonth;
}

// Calendar buckets follow the viewer's local day, even for UTC timestamps.
export function calendarDateKey(date) {
  const year = date.getFullYear();
  if (Number.isNaN(year)) throw new RangeError("Invalid time value");
  // Match yyyy's year of era for dates before AD 1.
  const yyyy = String(year > 0 ? year : 1 - year).padStart(4, "0");
  const month = String(date.getMonth() + 1).padStart(2, "0");
  return `${yyyy}-${month}-${String(date.getDate()).padStart(2, "0")}`;
}
