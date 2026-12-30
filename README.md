# Claude Agent Panel

**A plugin for JetBrains IDEs** (RubyMine, IntelliJ IDEA, PyCharm, WebStorm and others) that puts Claude Code in a side panel.

**Плагин для JetBrains IDE** (RubyMine, IntelliJ IDEA, PyCharm, WebStorm и других): Claude Code в боковой панели.

<img src="src/main/resources/about/en/chat.png" width="460" alt="Three chats in tabs. Claude asks to allow a change and shows it.">

- **Chats**: several at once, each in its own tab. Claude asks before it changes a file or runs a command, and you can open the whole edit as a diff first. Paste a screenshot with Ctrl+V to show Claude what you see.
- **While Claude works**: keep writing. Your messages wait, and Claude reads them after the current step, as in the terminal. Until then you can change or drop them.
- **Branches**: change a message you have sent and switch between its versions, or continue from any answer in a new tab.
- **Sessions**: every saved chat, including those from the terminal. Search, filter by folder, continue or delete.
- **Worktrees**: Claude works on a task in a copy of the project with a branch of its own. See the changes, merge them, or move a chat there with its history.
- **Skills**: those of the open project come first, then your starred ones.
- **Schedule**: Claude does a task at a set time while the project is open.
- **Remote control**: continue a chat on your phone or on claude.ai/code.
- **Usage**: your limits in the status bar and when they reset, next to the load of the processor, the graphics card and the memory.
- **Terminal**: a button that opens a new tab with `claude`.
- English and Russian.

## What you need

- A JetBrains IDE 2024.2 or newer
- [Claude Code](https://code.claude.com/docs) installed on your computer and signed in

The plugin starts the `claude` command that you already have. It has no sign-in of its own and collects no data.

## Install

Build the zip as described below, then choose **Settings | Plugins | ⚙ | Install Plugin from Disk…**

## Build

You need JDK 21. Gradle downloads it when it is missing.

```bash
./gradlew buildPlugin    # the zip appears in build/distributions
./gradlew test verifyPlugin
```

To build against an IDE that is already installed, instead of downloading RubyMine, add `-PinstalledIde=/path/to/ide`. It has to be version 2025.2. To check the plugin with other versions, use `./gradlew verifyPlugin -PverifyIn=/path/to/ide,/path/to/another`.

## Licence

[MIT](LICENSE) © 2026 David Kirakosyan

This is an unofficial plugin. It is not affiliated with or endorsed by Anthropic or JetBrains. Claude and Claude Code are trademarks of Anthropic.
