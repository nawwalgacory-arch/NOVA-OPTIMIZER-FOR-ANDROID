import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

Deno.serve(async (req) => {
  if (req.method !== "GET") return Response.json({ error: "method_not_allowed" }, { status: 405 });
  const expected = Deno.env.get("NOVA_ADMIN_SECRET");
  if (!expected || req.headers.get("x-nova-admin-secret") !== expected) {
    return Response.json({ error: "unauthorized" }, { status: 401 });
  }

  try {
    const supabase = createClient(
      Deno.env.get("SUPABASE_URL")!,
      Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
      { auth: { persistSession: false } },
    );
    const { data, error } = await supabase.from("licenses")
      .select("id,key_hash,duration_days,device_limit,created_at,activated_at,expires_at,revoked_at,license_devices(install_id,activated_at,last_seen_at)")
      .order("created_at", { ascending: false })
      .limit(200);
    if (error) throw error;

    const now = Date.now();
    const licenses = (data ?? []).map((item) => ({
      id: item.id,
      keyHint: item.key_hash.slice(0, 8),
      durationDays: item.duration_days,
      deviceLimit: item.device_limit,
      createdAt: item.created_at,
      activatedAt: item.activated_at,
      expiresAt: item.expires_at,
      revokedAt: item.revoked_at,
      deviceCount: item.license_devices?.length ?? 0,
      status: item.revoked_at ? "revoked" :
        !item.activated_at ? "unused" :
        new Date(item.expires_at).getTime() <= now ? "expired" : "active",
    }));
    return Response.json({ ok: true, licenses });
  } catch (_error) {
    return Response.json({ error: "server_error" }, { status: 500 });
  }
});
