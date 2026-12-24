import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getAuthenticatedUser, getServiceClient, getUserClient } from "../_shared/supabaseClient.ts";

/**
 * Permanently deletes the caller's account: storage objects (avatars,
 * profile-backgrounds AND chat-attachments), database rows, and auth user.
 */
export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const authHeader = req.headers.get("Authorization");
    const user = await getAuthenticatedUser(req);
    if (!user || !authHeader) {
      return new Response(
        JSON.stringify({ error: "Unauthorized: User authentication required" }),
        { status: 401, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const userId = user.id;
    const userClient = getUserClient(authHeader);
    const serviceClient = getServiceClient();

    // 1. Clean up storage files (profile-backgrounds, avatars, chat-attachments)
    try {
      const { data: bgFiles } = await serviceClient.storage.from("profile-backgrounds").list(userId);
      if (bgFiles && bgFiles.length > 0) {
        const bgPaths = bgFiles.map((f: { name: string }) => `${userId}/${f.name}`);
        await serviceClient.storage.from("profile-backgrounds").remove(bgPaths);
      }
    } catch (_storageErr) {
      console.warn("Profile background storage cleanup:", _storageErr);
    }

    try {
      const { data: avFiles } = await serviceClient.storage.from("avatars").list(userId);
      if (avFiles && avFiles.length > 0) {
        const avPaths = avFiles.map((f: { name: string }) => `${userId}/${f.name}`);
        await serviceClient.storage.from("avatars").remove(avPaths);
      }
    } catch (_avErr) {
      console.warn("Avatars storage cleanup:", _avErr);
    }

    // Chat-attachments live under <conversationId>/<uuid>.bin (no user prefix), so
    // they can only be located through the attachments rows owned/uploaded by the
    // account. Without this, encrypted media survived account deletion forever.
    try {
      const { data: attachRows, error: attachErr } = await serviceClient
        .from("attachments")
        .select("storage_path")
        .or(`owner_id.eq.${userId},uploader_id.eq.${userId}`);
      if (attachErr) throw attachErr;
      const paths = (attachRows ?? [])
        .map((r: { storage_path?: string | null }) => r.storage_path)
        .filter((p: string | null | undefined): p is string => !!p && p.length > 0);
      for (let i = 0; i < paths.length; i += 100) {
        const chunk = paths.slice(i, i + 100);
        const { error: removeErr } = await serviceClient.storage.from("chat-attachments").remove(chunk);
        if (removeErr) console.warn("Chat attachments storage cleanup chunk failed:", removeErr);
      }
    } catch (_attachStorageErr) {
      console.warn("Chat attachments storage cleanup:", _attachStorageErr);
    }

    // 2. Run database cleanup RPC with explicit error check
    const { error: rpcErr } = await userClient.rpc("delete_user_account");
    if (rpcErr) {
      console.warn("delete_user_account RPC returned error, executing fallback:", rpcErr);
      // Fallback direct cleanup with service client. Every step is checked: a
      // silently ignored error used to leave orphaned rows behind.
      const steps: Array<{ label: string; run: () => PromiseLike<{ error: unknown }> }> = [
        {
          label: "attachments",
          run: () => serviceClient.from("attachments").delete().or(`owner_id.eq.${userId},uploader_id.eq.${userId}`),
        },
        {
          label: "messages",
          run: () => serviceClient.from("messages").delete().eq("sender_id", userId),
        },
        {
          label: "conversation_members",
          run: () => serviceClient.from("conversation_members").delete().eq("account_id", userId),
        },
        {
          label: "devices",
          run: () => serviceClient.from("devices").delete().eq("account_id", userId),
        },
        {
          label: "telegram_links",
          run: () => serviceClient.from("telegram_links").delete().eq("account_id", userId),
        },
        {
          label: "telegram_challenges",
          run: () => serviceClient.from("telegram_challenges").delete().eq("account_id", userId),
        },
        {
          label: "user_crypto_backups",
          run: () => serviceClient.from("user_crypto_backups").delete().eq("account_id", userId),
        },
        {
          label: "hex_numbers",
          run: () =>
            serviceClient.from("hex_numbers")
              .update({ status: "available", owner_id: null, account_id: null })
              .or(`owner_id.eq.${userId},account_id.eq.${userId}`),
        },
        {
          label: "profiles",
          run: () => serviceClient.from("profiles").delete().eq("id", userId),
        },
      ];
      const failures: string[] = [];
      for (const step of steps) {
        try {
          const result = await step.run();
          if (result.error) {
            console.error(`Fallback cleanup failed for ${step.label}:`, result.error);
            failures.push(step.label);
          }
        } catch (e) {
          console.error(`Fallback cleanup threw for ${step.label}:`, e);
          failures.push(step.label);
        }
      }
      if (failures.length > 0) {
        return new Response(
          JSON.stringify({ error: "Account cleanup failed", failed_steps: failures }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
    }

    // 3. Delete user from auth.users via service role admin API
    const { error: deleteAuthErr } = await serviceClient.auth.admin.deleteUser(userId);
    if (deleteAuthErr && !deleteAuthErr.message?.toLowerCase().includes("not found")) {
      console.error("Error deleting auth user:", deleteAuthErr);
      return new Response(
        JSON.stringify({ error: "Failed to delete user account auth credentials", details: deleteAuthErr.message }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    return new Response(
      JSON.stringify({ success: true, message: "Account successfully and permanently deleted" }),
      { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  } catch (_e) {
    return new Response(
      JSON.stringify({ error: "Internal server error during account deletion" }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  }
}

if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
