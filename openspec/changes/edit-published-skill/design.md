# Design

The web client holds unsaved file changes in memory. Fetch the manifest and load individual files on demand. The authenticated server checks the pinned skill and version, reconstructs the original from the verified storage bundle, applies a file delta and synchronizes version fields. Use the existing publication transaction, storage paths, compensation, review, security scans, audit and indexing events. Reject stale bases, managed GitHub sources and pending reviews. Preserve the original assessment. Only an explicit confirmation for an is_ootb=no version sets a server timestamp.

File values are part of the downloadable archive. Display disclosure before submission. Never record file contents in edit audits or browser persistent storage. This feature provides no vault or credential testing. Existing publication and search consumers still process the document.
