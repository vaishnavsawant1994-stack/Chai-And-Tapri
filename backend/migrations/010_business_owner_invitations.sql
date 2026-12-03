-- Owner invitations are business-scoped, one-time secrets; only token hashes persist.
CREATE TABLE business_owner_invitations (
    invitation_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    business_id UUID NOT NULL REFERENCES businesses(business_id),
    shop_id UUID NOT NULL,
    email TEXT NOT NULL CHECK (length(email) BETWEEN 3 AND 254),
    token_hash BYTEA NOT NULL UNIQUE,
    invited_by UUID NOT NULL REFERENCES users(user_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    accepted_at TIMESTAMPTZ,
    accepted_user_id UUID REFERENCES users(user_id),
    FOREIGN KEY (business_id,shop_id) REFERENCES shops(business_id,shop_id),
    CHECK (expires_at > created_at),
    CHECK (NOT (revoked_at IS NOT NULL AND accepted_at IS NOT NULL)),
    CHECK ((accepted_at IS NULL) = (accepted_user_id IS NULL))
);
CREATE INDEX business_owner_invitation_pending_idx
    ON business_owner_invitations(business_id,created_at DESC)
    WHERE revoked_at IS NULL AND accepted_at IS NULL;

ALTER TABLE business_owner_invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE business_owner_invitations FORCE ROW LEVEL SECURITY;
CREATE POLICY business_owner_invitation_owner_scope ON business_owner_invitations
    USING (
      business_id = nullif(current_setting('app.current_business',true),'')::uuid
      AND EXISTS (
        SELECT 1 FROM business_memberships bm
        WHERE bm.business_id=business_owner_invitations.business_id
          AND bm.user_id=nullif(current_setting('app.current_user',true),'')::uuid
          AND bm.role='owner'
      )
    )
    WITH CHECK (
      business_id = nullif(current_setting('app.current_business',true),'')::uuid
      AND EXISTS (
        SELECT 1 FROM business_memberships bm
        WHERE bm.business_id=business_owner_invitations.business_id
          AND bm.user_id=nullif(current_setting('app.current_user',true),'')::uuid
          AND bm.role='owner'
      )
    );
CREATE POLICY business_owner_invitation_token_lookup ON business_owner_invitations FOR SELECT
    USING (token_hash=decode(nullif(current_setting('app.business_owner_invitation_hash',true),''),'hex'));
ALTER TABLE business_branch_audit
    DROP CONSTRAINT IF EXISTS business_branch_audit_action_check;
ALTER TABLE business_branch_audit
    ADD CONSTRAINT business_branch_audit_action_check
    CHECK (action IN ('branch_created','branch_renamed','branch_archived','branch_restored','device_registered','device_revoked',
      'owner_invitation_created','owner_invitation_revoked','owner_invitation_accepted'));
