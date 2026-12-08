# Nexus Workflow Builder V1

## Scope

Native ordered plan builder in Scripts. Select two or three distinct currently eligible capabilities, reorder or remove them, then review the command in chat. The builder never sends or executes a request automatically.

Supported steps: `python_check`, `tools_check`, `workspace_check`, `session_research`. Existing plan validation limits the sum of declared step timeouts to 60 seconds. Invalid recognized `/workflow` commands return a local denial. No model invocation is required for a valid local command.

Execution uses the existing single-use proposal ticket, explicit user approval, Guardian permission checks and durable job receipts. No separate execution engine, arbitrary shell, trading, remote calls, loops, scheduling or saved workflow library is introduced.

## Device acceptance

1. Open Scripts and expand Workflow Builder.
2. Select Python and tools checks; reorder them.
3. Review in chat; confirm nothing executes before sending and approving.
4. Check the existing job receipt and step order.
5. Deny a selected capability and confirm it cannot be dispatched.
6. Confirm existing chat drafts, attachments and active jobs prevent inappropriate builder submission.

## Validation status

Five new Python regression tests are included for exact step order, invalid commands, permissions, explicit one-use approval and fresh eligibility intersection. They have not been executed in this session. Android compilation and on-device UI acceptance are pending. The preceding Core result cards candidate also requires device validation. Draft branch only; no merge or deployment.
