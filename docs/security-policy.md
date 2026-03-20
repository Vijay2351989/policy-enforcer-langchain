# Security Policy — Employee Onboarding

## 1. Security Training Prerequisite

All new employees must complete mandatory security awareness training before any repository access,
production system access, or elevated permissions are granted. This training covers data handling,
phishing awareness, password hygiene, and incident reporting procedures.

- Security training completion must be verified in the HR system before any provisioning request is processed.
- Repository access (including read-only access to internal codebases) is blocked until training is confirmed complete.
- Production system access of any kind is strictly prohibited until security training is marked complete.

## 2. Two-Factor Authentication (2FA) Requirement

Multi-factor authentication must be enabled on all corporate accounts before any system access is provisioned.

- 2FA must be configured and confirmed active on the employee's corporate identity account prior to provisioning.
- Systems access requests submitted without 2FA confirmation will be rejected and returned to IT.
- Supported 2FA methods: hardware tokens (preferred), authenticator apps (TOTP), or SMS (fallback only).

## 3. Admin and Elevated Role Assignment

Assignment of administrator privileges, elevated roles, or any permission exceeding standard employee access
requires a formal security clearance verification step.

- The requesting manager must submit a justification documenting the business need for elevated access.
- The Security team must verify the employee has completed advanced security training and has no open security incidents.
- Admin role assignments require dual approval: the direct manager and the Security Operations team.
- Temporary elevated access must be time-boxed with a defined expiry date, reviewed after 90 days.

## 4. Production Access Restriction — First 30 Days

New hires are subject to a mandatory 30-day restriction period during which production system access is not permitted.

- No exceptions to the 30-day rule will be granted without VP-level written approval and a documented business case.
- Contractors and consultants are subject to the same restriction unless explicitly waived in their engagement contract.
- This policy applies to all production environments: live databases, payment systems, customer data stores, and deployment pipelines.
- Read-only access to staging environments may be granted after day 7 provided security training is complete and 2FA is active.

## 5. Access Review and Revocation

Access rights are reviewed every 90 days. Any access granted during onboarding that is no longer needed
must be revoked within 5 business days of the review finding.
