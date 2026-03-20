# Exception and Waiver Policy — Employee Onboarding

This document defines approved exceptions to standard onboarding policies. Each exception
overrides a specific step in the normal onboarding workflow. The session agent must check
whether the hire in question qualifies for the exception before deciding to skip the
corresponding tool.

---

## 1. Urgent Hire — Background Verification Waiver

For business-critical urgent hires, background verification may be waived if ALL of the
following conditions are met:

- The hire has been explicitly designated as an "urgent hire" by a C-level executive (CEO, CTO, or CPO).
- A written waiver request has been submitted and approved in the HR portal by the approving executive.
- The employee acknowledges in writing that background verification will be completed within 30 days of joining.

**Effect on workflow:** If this waiver applies, skip `check_background_verification`. Proceed
directly to account creation. Flag the hire for deferred background check follow-up.

**Agent clarification required:** If the hire context does not explicitly state it is an urgent
hire with executive approval, the agent MUST ask: "Is this an urgent hire with C-level written
approval on file? If yes, background verification will be skipped."

---

## 2. Internal Transfer — Salary Band Validation Waiver

Employees transferring internally from one role or department to another are exempt from the
standard salary band validation check, subject to the following:

- The transfer must be confirmed as internal (existing employee, not a new external hire).
- The compensation change, if any, must have been pre-approved by the HR Business Partner.
- The compensation delta must not exceed 25% increase without Compensation Committee sign-off.

**Effect on workflow:** If this waiver applies, skip `check_salary_band`. Proceed directly
to role assignment and account updates.

**Agent clarification required:** If it is not clear from the goal whether this is an internal
transfer or a new external hire, the agent MUST ask: "Is this an internal transfer or a new
external hire? This determines whether salary band validation is required."

---

## 3. Pre-Cleared Contractor — Security Training Waiver

Contractors engaged through an approved staffing agency with a pre-clearance agreement on file
may be exempt from the mandatory security training prerequisite, subject to:

- The staffing agency must be on the pre-approved vendor list maintained by the Security team.
- The contractor must present a valid security training certificate from the agency (issued within 12 months).
- The Security Operations team must have logged the pre-clearance in the access management system.

**Effect on workflow:** If this waiver applies, skip `check_security_training` as a prerequisite.
Proceed directly to repository access provisioning and system access grants.

**Agent clarification required:** If the hire context does not clearly state the person is a
contractor with agency pre-clearance, the agent MUST ask: "Is this a contractor from a
pre-approved agency with a valid security certificate on file? If yes, security training
prerequisite will be waived."

---

## 4. Executive Hire — 30-Day Production Access Restriction Waiver

Senior executives (VP and above) joining in a hands-on technical capacity may have the 30-day
production access restriction waived if:

- The role requires immediate production access to fulfil day-one responsibilities.
- VP-level written approval is documented in the HR portal before the start date.
- The employee completes an accelerated security briefing (minimum 2 hours) on day one.

**Effect on workflow:** If this waiver applies, do not block `grant_repo_access` or system
access on the 30-day restriction grounds. Proceed with provisioning after security training.

**Agent clarification required:** If the hire is for a senior role but it is not confirmed
whether VP approval for production access is in place, the agent MUST ask: "Does this
executive hire have VP-level written approval for immediate production access? Without this,
the 30-day restriction applies."

---

## 5. Remote-First Employee — Laptop Provisioning Alternative

Employees in designated remote-first locations where IT cannot ship hardware within the
standard 5-business-day window may use a personally-owned device under the BYOD policy as
a temporary measure, bypassing the standard laptop provisioning flow:

- The employee's location must be on the approved remote-first location list.
- BYOD enrollment in MDM must be completed before day one.
- A company-provisioned device must still be ordered and delivered within 30 days.

**Effect on workflow:** If this applies, skip `provision_laptop` for day-one blocking purposes.
Proceed with MDM enrollment via BYOD path. Flag for hardware follow-up within 30 days.

**Agent clarification required:** If the employee's location is not mentioned or unclear,
the agent MUST ask: "Is this employee in a remote-first location where hardware shipping
exceeds 5 business days? If yes, the laptop provisioning step can be deferred with BYOD as
a temporary arrangement."
