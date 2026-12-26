import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

async function requireAdmin(req: Request): Promise<{ service: any | null; reason: string }> {
  const url = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !anonKey || !serviceKey) return { service: null, reason: "server_not_configured" };

  const authorization = req.headers.get("Authorization") ?? "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!token) return { service: null, reason: "unauthorized" };

  const authClient = createClient(url, anonKey, {
    auth: { persistSession: false },
    global: { headers: { Authorization: `Bearer ${token}` } },
  });
  const { data: { user }, error: authError } = await authClient.auth.getUser();
  if (authError || !user) return { service: null, reason: "unauthorized" };

  const service = createClient(url, serviceKey, { auth: { persistSession: false } });
  const { data: admin, error } = await service.from("nova_admins")
    .select("user_id").eq("user_id", user.id).eq("active", true).maybeSingle();
  if (error) return { service: null, reason: "admin_check_failed" };
  if (!admin) return { service: null, reason: "unauthorized" };
  return { service, reason: "ok" };
}

Deno.serve(async (req) => {
  if (req.method !== "GET") return Response.json({ error: "method_not_allowed" }, { status: 405 });
  try {
    const access = await requireAdmin(req);
    if (!access.service) {
      const status = access.reason === "server_not_configured" ? 503 : 401;
      return Response.json({ error: access.reason }, { status });
    }
    const supabase = access.service;
    const { data, error }: { data: any[] | null; error: any } = await supabase.from("licenses")
      .select("id,key_hash,access_tier,duration_days,duration_months,device_limit,created_at,activated_at,expires_at,revoked_at,license_devices(install_id,activated_at,last_seen_at)")
      .order("created_at", { ascending: false }).limit(200);
    if (error) throw error;
    const now = Date.now();
    const licenses = (data ?? []).map((item) => ({
      id: item.id, keyHint: item.key_hash.slice(0, 8), tier: item.access_tier,
      durationDays: item.duration_days, durationMonths: item.duration_months,
      deviceLimit: item.device_limit, createdAt: item.created_at,
      activatedAt: item.activated_at, expiresAt: item.expires_at,
      revokedAt: item.revoked_at, deviceCount: item.license_devices?.length ?? 0,
      status: item.revoked_at ? "revoked" : !item.activated_at ? "unused" :
        new Date(item.expires_at).getTime() <= now ? "expired" : "active",
    }));
    return Response.json({ ok: true, licenses });
  } catch (_error) {
    return Response.json({ error: "server_error" }, { status: 500 });
  }
});
