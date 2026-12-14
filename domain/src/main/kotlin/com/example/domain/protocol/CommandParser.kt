package com.example.domain.protocol

sealed interface SmsCommand {
  data class SysReg(val inviteCode: String) : SmsCommand
  data object SysHelp : SmsCommand
  data object SysStatus : SmsCommand

  data class WebOpen(val url: String) : SmsCommand
  data object WebNext : SmsCommand
  data object WebPrev : SmsCommand
  data object WebLinks : SmsCommand
  data class WebLink(val index: Int) : SmsCommand
  data object WebBack : SmsCommand
  data object WebForward : SmsCommand
  data object WebRefresh : SmsCommand
  data object WebHome : SmsCommand
  data object WebStop : SmsCommand

  data object TgStatus : SmsCommand
  data object TgChats : SmsCommand
  data object TgGroups : SmsCommand
  data object TgChannels : SmsCommand
  data class TgRead(val chatIdOrIndex: String) : SmsCommand
  data class TgSub(val chatIdOrIndex: String) : SmsCommand
  data class TgUnsub(val chatIdOrIndex: String) : SmsCommand
  data object TgMore : SmsCommand
  data object TgSkip : SmsCommand

  data class Unknown(val rawText: String) : SmsCommand
}

object CommandParser {
  fun parse(rawInput: String): SmsCommand {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return SmsCommand.Unknown(rawInput)

    val tokens = trimmed.split(Regex("\\s+"))
    val first = tokens[0].uppercase()
    val second = tokens.getOrNull(1)?.uppercase()

    return when (first) {
      "HELP" -> SmsCommand.SysHelp
      "SYS" -> when (second) {
        "REG" -> tokens.getOrNull(2)?.takeIf { it.isNotBlank() }
          ?.let { SmsCommand.SysReg(it.trim()) }
          ?: SmsCommand.Unknown(rawInput)
        "HELP" -> SmsCommand.SysHelp
        "STATUS" -> SmsCommand.SysStatus
        else -> SmsCommand.Unknown(rawInput)
      }
      "WEB" -> when (second) {
        "OPEN" -> {
          val url = tokens.drop(2).joinToString(" ").trim()
          if (url.isNotEmpty()) SmsCommand.WebOpen(url) else SmsCommand.Unknown(rawInput)
        }
        "NEXT" -> SmsCommand.WebNext
        "PREV" -> SmsCommand.WebPrev
        "LINKS" -> SmsCommand.WebLinks
        "LINK" -> tokens.getOrNull(2)?.toIntOrNull()
          ?.takeIf { it > 0 }
          ?.let { SmsCommand.WebLink(it) }
          ?: SmsCommand.Unknown(rawInput)
        "BACK" -> SmsCommand.WebBack
        "FORWARD" -> SmsCommand.WebForward
        "REFRESH" -> SmsCommand.WebRefresh
        "HOME" -> SmsCommand.WebHome
        "STOP" -> SmsCommand.WebStop
        else -> SmsCommand.Unknown(rawInput)
      }
      "TG" -> when (second) {
        "STATUS" -> SmsCommand.TgStatus
        "CHATS" -> SmsCommand.TgChats
        "GROUPS" -> SmsCommand.TgGroups
        "CHANNELS" -> SmsCommand.TgChannels
        "READ" -> tokens.getOrNull(2)?.takeIf { it.isNotBlank() }
          ?.let { SmsCommand.TgRead(it) }
          ?: SmsCommand.Unknown(rawInput)
        "SUB" -> tokens.getOrNull(2)?.takeIf { it.isNotBlank() }
          ?.let { SmsCommand.TgSub(it) }
          ?: SmsCommand.Unknown(rawInput)
        "UNSUB" -> tokens.getOrNull(2)?.takeIf { it.isNotBlank() }
          ?.let { SmsCommand.TgUnsub(it) }
          ?: SmsCommand.Unknown(rawInput)
        "MORE" -> SmsCommand.TgMore
        "SKIP" -> SmsCommand.TgSkip
        else -> SmsCommand.Unknown(rawInput)
      }
      else -> SmsCommand.Unknown(rawInput)
    }
  }
}
