import { NextResponse } from "next/server";
import { getAuthenticatedUser } from "@/lib/auth";
import {
  buildNotificationImportKey,
  buildNotificationReviewKey,
  parseBankNotification,
  getNonTransactionReason,
} from "@/lib/bank-import-parser";

const MAX_MESSAGE_LENGTH = 4_000;
const MAX_SENDER_LENGTH = 160;
const MAX_PACKAGE_LENGTH = 240;
type NotificationEnvelope = {
  message: string;
  sender: string | null;
  capturedAt: string;
  sourcePackage: string | null;
  sourceKey: string | null;
};

function nullableText(value: unknown, maxLength: number) {
  if (typeof value !== "string") return null;
  const text = value.trim();
  return text ? text.slice(0, maxLength) : null;
}

function validTimestamp(value: unknown, fallback?: string | null) {
  const primary = new Date(String(value ?? ""));
  if (!Number.isNaN(primary.getTime())) return primary.toISOString();
  const secondary = new Date(String(fallback ?? ""));
  return Number.isNaN(secondary.getTime()) ? null : secondary.toISOString();
}

function parseEnvelope(body: Record<string, unknown>): NotificationEnvelope | null {
  if (!body || typeof body !== "object" || Array.isArray(body)) return null;
  const message = typeof body.message === "string" ? body.message.trim() : "";
  if (!message || message.length > MAX_MESSAGE_LENGTH) return null;
  const capturedAt = validTimestamp(body.capturedAt);
  const sourcePackage = nullableText(body.sourcePackage, MAX_PACKAGE_LENGTH);
  const sourceKey = nullableText(body.sourceKey, 256);
  if (!capturedAt || !sourcePackage || !sourceKey) return null;
  return {
    message,
    sender: nullableText(body.sender, MAX_SENDER_LENGTH),
    capturedAt,
    sourcePackage,
    sourceKey,
  };
}

export async function POST(req: Request) {
  const startedAt = Date.now();
  try {
    const authUser = await getAuthenticatedUser(req);
    if (!authUser) return NextResponse.json({ error: "Unauthorized" }, { status: 401 });

    let body: Record<string, unknown>;
    try {
      body = (await req.json()) as Record<string, unknown>;
    } catch {
      return NextResponse.json({ error: "Invalid JSON body" }, { status: 400 });
    }
    const envelope = parseEnvelope(body);
    if (!envelope) {
      return NextResponse.json(
        { error: "A valid message and capturedAt are required" },
        { status: 400 }
      );
    }

    const excluded = getNonTransactionReason(envelope.message);
    const deterministic = excluded
      ? { kind: "non_transaction" as const, reason: excluded }
      : parseBankNotification(envelope.message, envelope);
    const result = deterministic ?? { kind: "unparsed" as const, reason: "No unambiguous completed bank movement" };
    const parser = "regex";

    if (result.kind === "non_transaction" || result.kind === "unparsed") {
      return NextResponse.json({ ...result, parser });
    }
    if (result.kind === "review_event") {
      return NextResponse.json({
        kind: "review_event",
        event: result.event,
        importSource: "sms_notification_review",
        importSourceKey:
          buildNotificationReviewKey(result.event, envelope) ?? envelope.sourceKey,
        parser,
      });
    }
    return NextResponse.json({
      kind: "transaction",
      parsed: result.parsed,
      importSource: "sms_notification",
      importSourceKey:
        buildNotificationImportKey(result.parsed, envelope) ?? envelope.sourceKey,
      parser,
    });
  } catch (error) {
    console.error("[API /bank-imports/parse] Unexpected parser failure", {
      error: error instanceof Error ? error.name : "UnknownError",
      latencyMs: Date.now() - startedAt,
    });
    return NextResponse.json({ error: "Failed to parse financial notification" }, { status: 500 });
  }
}
