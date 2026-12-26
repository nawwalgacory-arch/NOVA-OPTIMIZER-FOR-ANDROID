import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

async function sha256(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value.trim().toUpperCase()));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return Response.json({ error: "method_not_allowed" }, { status: 405 });
  const expected = Deno.env.get("NOVA_ADMIN_SECRET");
  if (!expected || req.headers.get("x-nova-admin-secret") !== expected) {
    return Response.json({ error: "unauthorized" }, { status: 401 });
  }

  try {
    const { licenseKey } = await req.json();
    if (typeof licenseKey !== "string" || licenseKey.length < 8 || licenseKey.length > 128) {
      return Response.json({ error: "invalid_request" }, { status: 400 });
    }

    const supabase = createClient(
      Deno.env.get("SUPABASE_URL")!,
      Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
      { auth: { persistSession: false } },
    );
    const { data, error } = await supabase.from("licenses")
      .update({ revoked_at: new Date().toISOString() })
      .eq("key_hash", await sha256(licenseKey))
      .is("revoked_at", null)
      .select("id")
      .maybeSingle();
    if (error) throw error;
    if (!data) return Response.json({ ok: false, reason: "not_found_or_already_revoked" }, { status: 404 });
    return Response.json({ ok: true });
  } catch (_error) {
    return Response.json({ error: "server_error" }, { status: 500 });
  }
});
