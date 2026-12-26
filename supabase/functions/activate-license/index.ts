import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

async function sha256(value: string): Promise<string> {
  const bytes = new TextEncoder().encode(value.trim().toUpperCase());
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") {
    return Response.json({ ok: false, reason: "method_not_allowed" }, { status: 405, headers: corsHeaders });
  }

  try {
    const { licenseKey, installId } = await req.json();
    if (typeof licenseKey !== "string" || licenseKey.length < 8 || licenseKey.length > 128 ||
        typeof installId !== "string" || installId.length < 16 || installId.length > 128) {
      return Response.json({ ok: false, reason: "invalid_request" }, { status: 400, headers: corsHeaders });
    }

    const url = Deno.env.get("SUPABASE_URL");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!url || !serviceKey) throw new Error("Server configuration is incomplete");

    const supabase = createClient(url, serviceKey, { auth: { persistSession: false } });
    const { data, error } = await supabase.rpc("activate_nova_license", {
      p_key_hash: await sha256(licenseKey),
      p_install_id: installId,
    });
    if (error) throw error;

    const status = data?.ok ? 200 : 403;
    return Response.json(data, { status, headers: corsHeaders });
  } catch (_error) {
    return Response.json({ ok: false, reason: "server_error" }, { status: 500, headers: corsHeaders });
  }
});
