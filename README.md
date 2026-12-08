# DuckChat

A [CloudStream](https://github.com/recloudstream/cloudstream) extension that
brings DuckDuckGo's anonymous AI chat into the app. No account, no login, no
API keys: open the provider settings and chat.

## What it does

- **Chat without an account** - the guest session bootstraps itself, exactly
  like opening the chat site in a browser.
- **Model picker** - GPT, Claude, Mistral, Gemma and gpt-oss models with the
  reasoning level (Fast / Reasoning / Extended) each one supports.
- **Live answer stream** - answers and the model's thinking arrive as the
  response streams in.
- **File attachments** - attach a document or image to a message; it is sent
  inline with the conversation.
- **Persistent history** - the conversation survives reopening the app, and
  a new chat is one tap away.

## How to use

1. Install CloudStream (pre-release).
2. Add this repository in Settings - Extensions - Add repository:
   `https://github.com/senkuboy0-cyber/DuckChat/raw/main/repo.json`
3. Install the **Duck Chat** extension.
4. Open the extension's settings - the chat screen opens from there.

## How it works

The chat service hands every guest a JavaScript anti-abuse challenge that a
real browser is expected to execute. This extension solves that challenge
on-device: it runs the probe inside an embedded JavaScript engine against a
small emulation of a clean browser page, then hashes the reported
fingerprints the same way the web client does and attaches the result to
every request. Conversations are stateless, so the full history is replayed
with each message. Attachments travel inline as base64 content parts,
matching the site's own upload format.

## Building

```
./gradlew :DuckChatProvider:make
```

The build outputs a `.cs3` plugin file that can be sideloaded or published on
the `builds` branch for the repository index.

## Notes

- The service blocks datacenter IPs (ERR_BN_LIMIT). Mobile and home networks
  work best.
- This project is not affiliated with DuckDuckGo.

## License

[MIT](LICENSE)
