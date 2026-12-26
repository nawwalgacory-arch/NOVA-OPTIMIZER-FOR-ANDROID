import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

function randomKey(): string {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = crypto.getRandomValues(new Uint8Array(20));
  const parts = Array.from(bytes, (b) => alphabet[b % alphabet.length]);
  return "NOVA-" + parts.join("").match(/.{1,5}/g)!.join("-");
}

async function sha256(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

async function requireAdmin(req: Request) {
  const authorization = req.headers.get("Authorization") ?? "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!token) return null;
  const url = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !anonKey || !serviceKey) return null;

  const authClient = createClient(url, anonKey, {
    auth: { persistSession: false },
    global: { headers: { Authorization: `Bearer ${token}` } },
  });
  const { data: { user }, error: authError } = await authClient.auth.getUser();
  if (authError || !user) return null;

  const service = createClient(url, serviceKey, { auth: { persistSession: false } });
  const { data: admin, error } = await service.from("nova_admins")
    .select("user_id").eq("user_id", user.id).eq("active", true).maybeSingle();
  if (error || !admin) return null;
  return service;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return Response.json({ error: "method_not_allowed" }, { status: 405 });
  try {
    const supabase = await requireAdmin(req);
    if (!supabase) return Response.json({ error: "unauthorized" }, { status: 401 });
    const { tier = "USER", durationDays, durationMonths, deviceLimit = 1 } = await req.json();
    const validTier = tier === "USER" || tier === "SUPPORT";
    const validDuration = tier === "SUPPORT"
      ? durationMonths === 3 && durationDays === undefined
      : Number.isInteger(durationDays) && durationDays >= 1 && durationDays <= 3650 && durationMonths === undefined;
    if (!validTier || !validDuration || !Number.isInteger(deviceLimit) || deviceLimit < 1 || deviceLimit > 100) {
      return Response.json({ error: "invalid_parameters" }, { status: 400 });
    }
    const licenseKey = randomKey();
    const { error } = await supabase.from("licenses").insert({
      key_hash: await sha256(licenseKey),
      access_tier: tier,
      duration_days: tier === "USER" ? durationDays : 90,
      duration_months: tier === "SUPPORT" ? 3 : null,
      device_limit: deviceLimit,
    });
    if (error) throw error;
    return Response.json({ ok: true, licenseKey, tier,
      duration: tier === "SUPPORT" ? "3 calendar months" : durationDays + " days",
      deviceLimit }, { status: 201 });
  } catch (_error) {
    return Response.json({ error: "server_error" }, { status: 500 });
  }
});
