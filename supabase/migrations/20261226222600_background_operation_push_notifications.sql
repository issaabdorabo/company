-- Push notifications for shared warehouse operations.
-- Notification recipients are still selected by the existing operation RPCs and canView grants.
-- pg_net keeps the remote FCM request outside the stock-operation transaction.

CREATE EXTENSION IF NOT EXISTS pg_net WITH SCHEMA extensions;

CREATE TABLE public.device_push_tokens (
    device_id uuid PRIMARY KEY REFERENCES public.devices(id) ON DELETE CASCADE,
    workspace_id uuid NOT NULL REFERENCES public.workspaces(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    fcm_token text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT device_push_tokens_token_not_empty CHECK (btrim(fcm_token) <> ''),
    CONSTRAINT device_push_tokens_token_length CHECK (char_length(fcm_token) BETWEEN 50 AND 4096)
);

CREATE INDEX device_push_tokens_user_workspace_idx
    ON public.device_push_tokens (workspace_id, user_id);

ALTER TABLE public.device_push_tokens ENABLE ROW LEVEL SECURITY;

CREATE POLICY device_push_tokens_select_self
ON public.device_push_tokens
FOR SELECT TO authenticated
USING (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.id = device_push_tokens.device_id
          AND d.workspace_id = device_push_tokens.workspace_id
          AND d.user_id = (SELECT auth.uid())
          AND NOT d.is_revoked
    )
);

CREATE POLICY device_push_tokens_insert_self
ON public.device_push_tokens
FOR INSERT TO authenticated
WITH CHECK (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.id = device_push_tokens.device_id
          AND d.workspace_id = device_push_tokens.workspace_id
          AND d.user_id = (SELECT auth.uid())
          AND NOT d.is_revoked
    )
);

CREATE POLICY device_push_tokens_update_self
ON public.device_push_tokens
FOR UPDATE TO authenticated
USING (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.id = device_push_tokens.device_id
          AND d.workspace_id = device_push_tokens.workspace_id
          AND d.user_id = (SELECT auth.uid())
          AND NOT d.is_revoked
    )
)
WITH CHECK (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.id = device_push_tokens.device_id
          AND d.workspace_id = device_push_tokens.workspace_id
          AND d.user_id = (SELECT auth.uid())
          AND NOT d.is_revoked
    )
);

GRANT SELECT, INSERT, UPDATE ON public.device_push_tokens TO authenticated;
REVOKE ALL ON public.device_push_tokens FROM anon;

COMMENT ON TABLE public.device_push_tokens IS
'FCM tokens bound to an authenticated, active workspace device. Never stores service-account credentials.';

CREATE OR REPLACE FUNCTION public.register_device_push_token(
    p_workspace uuid,
    p_device uuid,
    p_fcm_token text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = ''
AS $function$
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'AUTH_REQUIRED';
    END IF;

    IF p_workspace IS NULL OR p_device IS NULL
       OR p_fcm_token IS NULL
       OR char_length(p_fcm_token) NOT BETWEEN 50 AND 4096
    THEN
        RAISE EXCEPTION 'INVALID_PUSH_TOKEN';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.id = p_device
          AND d.workspace_id = p_workspace
          AND d.user_id = auth.uid()
          AND NOT d.is_revoked
    ) THEN
        RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED';
    END IF;

    INSERT INTO public.device_push_tokens AS existing (
        device_id, workspace_id, user_id, fcm_token, created_at, updated_at
    )
    VALUES (
        p_device, p_workspace, auth.uid(), p_fcm_token, now(), now()
    )
    ON CONFLICT (device_id) DO UPDATE
    SET workspace_id = EXCLUDED.workspace_id,
        user_id = EXCLUDED.user_id,
        fcm_token = EXCLUDED.fcm_token,
        updated_at = now()
    WHERE existing.user_id = auth.uid()
      AND existing.workspace_id = p_workspace;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'PUSH_TOKEN_DEVICE_OWNERSHIP_CONFLICT';
    END IF;

    RETURN true;
END;
$function$;

REVOKE ALL ON FUNCTION public.register_device_push_token(uuid, uuid, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.register_device_push_token(uuid, uuid, text) TO authenticated;

-- A random internal webhook secret is generated once and stored encrypted in Vault.
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM vault.secrets WHERE name = 'operation_push_webhook_secret'
    ) THEN
        PERFORM vault.create_secret(
            encode(extensions.gen_random_bytes(32), 'hex'),
            'operation_push_webhook_secret',
            'Private authentication secret for the operation push webhook'
        );
    END IF;
END;
$block$;

-- Only the Supabase service role may retrieve webhook/service-account configuration.
-- The Firebase Admin SDK service-account JSON is intentionally added to Vault separately.
CREATE OR REPLACE FUNCTION public.get_operation_push_config()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_claims jsonb;
    v_role text;
    v_webhook_secret text;
    v_firebase_service_account text;
BEGIN
    v_claims := NULLIF(current_setting('request.jwt.claims', true), '')::jsonb;
    v_role := COALESCE(
        NULLIF(current_setting('request.jwt.claim.role', true), ''),
        v_claims ->> 'role'
    );

    IF v_role IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'SERVICE_ROLE_REQUIRED';
    END IF;

    SELECT s.decrypted_secret
      INTO v_webhook_secret
      FROM vault.decrypted_secrets s
     WHERE s.name = 'operation_push_webhook_secret'
     LIMIT 1;

    SELECT s.decrypted_secret
      INTO v_firebase_service_account
      FROM vault.decrypted_secrets s
     WHERE s.name = 'firebase_fcm_service_account'
     LIMIT 1;

    RETURN jsonb_build_object(
        'webhook_secret', v_webhook_secret,
        'firebase_service_account_json', v_firebase_service_account
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.get_operation_push_config() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.get_operation_push_config() TO service_role;

-- This trigger only queues an asynchronous HTTP request. It never waits for FCM,
-- and any push failure is deliberately isolated from the saved notification/stock operation.
CREATE OR REPLACE FUNCTION private.enqueue_operation_push_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_webhook_secret text;
    v_firebase_service_account text;
BEGIN
    SELECT s.decrypted_secret
      INTO v_webhook_secret
      FROM vault.decrypted_secrets s
     WHERE s.name = 'operation_push_webhook_secret'
     LIMIT 1;

    SELECT s.decrypted_secret
      INTO v_firebase_service_account
      FROM vault.decrypted_secrets s
     WHERE s.name = 'firebase_fcm_service_account'
     LIMIT 1;

    -- The application can be built/deployed before the Firebase service account
    -- is installed. Notifications remain recorded and will not fail stock writes.
    IF NULLIF(v_webhook_secret, '') IS NULL
       OR NULLIF(v_firebase_service_account, '') IS NULL
    THEN
        RETURN NEW;
    END IF;

    PERFORM net.http_post(
        url := 'https://qwnflmkpmomacznvzodx.supabase.co/functions/v1/send-operation-push',
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-operation-push-secret', v_webhook_secret
        ),
        body := jsonb_build_object(
            'notification_id', NEW.id,
            'workspace_id', NEW.workspace_id
        ),
        timeout_milliseconds := 2000
    );

    RETURN NEW;
EXCEPTION
    WHEN OTHERS THEN
        RAISE WARNING 'Unable to queue operation push for notification %: %',
            NEW.id, SQLERRM;
        RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION private.enqueue_operation_push_notification() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_enqueue_operation_push_notification ON public.user_notifications;
CREATE TRIGGER trg_enqueue_operation_push_notification
AFTER INSERT ON public.user_notifications
FOR EACH ROW
EXECUTE FUNCTION private.enqueue_operation_push_notification();
