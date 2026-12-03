-- Extend the append-only business/branch audit vocabulary for owner profile edits.
ALTER TABLE business_branch_audit
  DROP CONSTRAINT IF EXISTS business_branch_audit_action_check;
ALTER TABLE business_branch_audit
  ADD CONSTRAINT business_branch_audit_action_check
  CHECK (action IN (
    'branch_created','branch_renamed','branch_archived','branch_restored',
    'device_registered','device_revoked',
    'owner_invitation_created','owner_invitation_revoked','owner_invitation_accepted',
    'business_profile_updated'
  ));
