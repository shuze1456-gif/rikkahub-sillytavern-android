# Optional multi-bubble replies

Enable **Allow AI to reply in multiple bubbles** in Chat → Stickers → Manage. It is off by default and is not restored from a backup. It is available in regular foreground chat with tool-capable models, not in Tavern mode or background messages. The assistant decides when to use it. Streaming normal replies work unchanged; a structured reply appears once its tool arguments are complete, not bubble by bubble while the JSON arrives.

A structured reply contains two to six ordered pieces in the same assistant turn. Text preserves its line breaks and Markdown. The model may put one already-described local sticker **between two text items** only if both normal sticker permissions are enabled; it never receives image data or local paths. No setting is changed for manual stickers. There is no follow-up generation to summarize a successful standalone tool action. Chat operations such as branching, regeneration and deletion apply to the whole turn, not each individual bubble.

The pieces are ordinary text and image message parts, so the existing conversation serialization, attachments, backup and export paths apply. Switching the feature off prevents new structured replies without changing already-saved messages. No database migration or OAuth/provider change is needed.
