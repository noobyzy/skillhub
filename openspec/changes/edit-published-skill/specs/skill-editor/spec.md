## ADDED Requirements

### Requirement: Administrator editing
The service SHALL restrict reads and writes to super admins, namespace members with SKILL_ADMIN and namespace ADMIN or OWNER sessions with read access and maintain the existing registry identity, owner and visibility.

#### Scenario: File changes
- **WHEN** an administrator changes, adds, replaces or removes files and confirms a new version
- **THEN** the server validates the package, saves all files and a ZIP under the new storage directory and retains every historical version

#### Scenario: Unsafe or conflicting operation
- **WHEN** an editor attempts to delete SKILL.md, reuse a version, submit against a stale version or traverse a path
- **THEN** the service refuses the operation without changing the current published bundle

### Requirement: Version-specific configuration
The market and detail page SHALL show the confirmation time and a checked configured indicator with the previous readiness label struck through for a confirmed version.

#### Scenario: Non-ready skill
- **WHEN** an administrator confirms configuration for the new version
- **THEN** the original dependency.is_ootb and historical version indicators stay unchanged

#### Scenario: Change only the confirmation
- **WHEN** an authorized editor changes the configured mark without other file edits
- **THEN** a new version is still required, and SkillHub synchronizes the version fields without testing any provider
