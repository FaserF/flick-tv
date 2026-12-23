import React, { useEffect, useState } from "react";
import { Send } from "lucide-react";
import { useI18n } from "../i18n";
import { fetchAgents, fetchTopology, sendHermesChat } from "../lib/api";

export function HermesView() {
  const { t } = useI18n();
  const [prompt, setPrompt] = useState("");
  const [reply, setReply] = useState<string | null>(null);
  const [agents, setAgents] = useState<string | null>(null);
  const [topology, setTopology] = useState<string | null>(null);

  const load = () => {
    fetchAgents().then((d) => setAgents(JSON.stringify(d, null, 2))).catch(() => setAgents(null));
    fetchTopology().then((d) => setTopology(JSON.stringify(d, null, 2))).catch(() => setTopology(null));
  };

  useEffect(() => {
    load();
  }, []);

  const onSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!prompt.trim()) return;
    try {
      const res = await sendHermesChat(prompt.trim());
      setReply(res.reply ?? res.response ?? JSON.stringify(res));
      setPrompt("");
    } catch {
      setReply(t("common.error"));
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-semibold text-white">{t("hermes.title")}</h1>
          <p className="text-sm text-zinc-400">{t("hermes.subtitle")}</p>
        </div>
        <button
          type="button"
          onClick={load}
          className="rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs font-medium text-zinc-200 hover:bg-zinc-800"
        >
          {t("hermes.refresh")}
        </button>
      </div>

      <form onSubmit={onSubmit} className="flex gap-2">
        <input
          value={prompt}
          onChange={(e) => setPrompt(e.target.value)}
          placeholder={t("hermes.chat_placeholder")}
          className="flex-1 rounded-xl border border-white/10 bg-zinc-900/70 px-4 py-2.5 text-sm text-white placeholder-zinc-500 focus:border-sky-400/50 focus:outline-none"
        />
        <button
          type="submit"
          className="flex items-center gap-1.5 rounded-xl bg-sky-500 px-4 py-2.5 text-sm font-medium text-zinc-950 hover:bg-sky-400"
        >
          <Send className="h-4 w-4" />
          <span>{t("hermes.send")}</span>
        </button>
      </form>

      {reply && (
        <div className="rounded-2xl border border-sky-400/20 bg-sky-950/30 p-4 text-sm text-sky-100 whitespace-pre-wrap">
          {reply}
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <div className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
          <h2 className="mb-2 text-sm font-semibold text-white">{t("hermes.agents")}</h2>
          <pre className="max-h-56 overflow-auto text-xs text-zinc-300">{agents ?? t("common.offline")}</pre>
        </div>
        <div className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
          <h2 className="mb-2 text-sm font-semibold text-white">{t("hermes.topology")}</h2>
          <pre className="max-h-56 overflow-auto text-xs text-zinc-300">{topology ?? t("common.offline")}</pre>
        </div>
      </div>
    </div>
  );
}
