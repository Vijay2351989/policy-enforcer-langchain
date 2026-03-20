# IT Provisioning Policy — Employee Onboarding

## 1. Laptop and Hardware Provisioning

All laptop and hardware provisioning requires an approved hardware requisition before any device is ordered or allocated.

- The hiring manager must submit a Hardware Requisition Request (HRR) in the IT portal at least 5 business days before the employee's start date.
- Standard hardware configurations are pre-approved; non-standard or premium configurations require IT Director approval.
- Devices are allocated from existing inventory when available; if inventory is depleted, procurement lead times apply and HR must be notified to adjust the start date if necessary.
- Employees must acknowledge receipt of equipment via the IT portal before the device is registered to their profile.

## 2. Software License Verification

Software licenses must be confirmed available and allocated before any software is assigned to an employee.

- IT must verify license availability in the license management system before provisioning any software.
- If no license is available, IT must initiate a procurement request and notify the hiring manager of the expected availability timeline.
- Software requiring vendor-specific configuration (e.g., IDEs, design tools, ERP access) must be configured and validated by IT before handover.
- Open-source and free-tier tools do not require license verification but must still be logged in the software asset register.

## 3. VPN Access Requirements

VPN access will only be granted after the employee has successfully completed mandatory security training.

- VPN credentials are generated and distributed only after the security training completion flag is set in the HR system.
- Remote employees must have VPN configured and tested before their start date to ensure productive Day 1.
- VPN access is tied to the employee's corporate identity account; deprovisioning the account automatically revokes VPN access.
- Split-tunnel VPN configurations require additional approval from the Network Security team.

## 4. Mobile Device Management (MDM) Enrollment

All company-provisioned devices must be enrolled in the approved Mobile Device Management (MDM) platform
before the device is handed over to the employee.

- MDM enrollment must be completed and confirmed by IT before the device leaves the IT department.
- Devices not enrolled in MDM may not be used to access corporate systems, email, or data.
- Enrollment includes: device encryption enforcement, remote wipe capability registration, screen lock policy application, and corporate certificate installation.
- BYOD (Bring Your Own Device) arrangements require a separate MDM enrollment under the BYOD policy profile; personal data partitions are isolated from corporate data.

## 5. Account Provisioning Sequence

Account provisioning must follow this sequence to ensure all prerequisites are met:

1. Confirm background check cleared (HR system)
2. Confirm security training completed (HR system)
3. Confirm 2FA enabled (Identity Provider)
4. Provision corporate email account
5. Provision internal systems access (JIRA, Confluence, Git)
6. Provision role-specific application access
7. Provision VPN credentials
8. Enroll device in MDM
9. Issue device to employee

Any step that is out of sequence must be escalated to the IT Manager for a formal exception approval.
