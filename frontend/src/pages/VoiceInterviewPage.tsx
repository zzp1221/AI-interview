import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { voiceInterviewApi, VoiceInterviewWebSocket } from '../api/voiceInterview';
import { skillApi, type SkillDTO } from '../api/skill';
import { Loader2, Mic, PhoneOff, PlayCircle } from 'lucide-react';

const TARGET_SAMPLE_RATE = 16000;

export default function VoiceInterviewPage() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const parsedSessionId = Number(params.get('session'));
  const linkedSessionId = Number.isSafeInteger(parsedSessionId) && parsedSessionId > 0 ? parsedSessionId : null;
  const resumeId = Number(params.get('resume'));
  const [skills, setSkills] = useState<SkillDTO[]>([]);
  const [skillId, setSkillId] = useState('java-backend');
  const [sessionId, setSessionId] = useState<number | null>(null);
  const [connected, setConnected] = useState(false);
  const [starting, setStarting] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [recording, setRecording] = useState(false);
  const [subtitles, setSubtitles] = useState<string[]>([]);
  const [messages, setMessages] = useState<Array<{ role: 'ai' | 'user'; text: string }>>([]);
  const [draft, setDraft] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [phase, setPhase] = useState<'INTRO' | 'TECH' | 'PROJECT' | 'HR'>('TECH');
  const wsRef = useRef<VoiceInterviewWebSocket | null>(null);
  const audioContextRef = useRef<AudioContext | null>(null);
  const processorRef = useRef<ScriptProcessorNode | null>(null);
  const sourceRef = useRef<MediaStreamAudioSourceNode | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const silenceGainRef = useRef<GainNode | null>(null);
  const isRecordingRef = useRef(false);
  const audioQueueRef = useRef<string[]>([]);
  const audioPlayingRef = useRef(false);

  const cleanupAudioCapture = async () => {
    isRecordingRef.current = false;
    setRecording(false);
    processorRef.current?.disconnect();
    sourceRef.current?.disconnect();
    silenceGainRef.current?.disconnect();
    mediaStreamRef.current?.getTracks().forEach((track) => track.stop());
    processorRef.current = null;
    sourceRef.current = null;
    silenceGainRef.current = null;
    mediaStreamRef.current = null;
    if (audioContextRef.current) {
      await audioContextRef.current.close();
      audioContextRef.current = null;
    }
  };

  useEffect(() => {
    return () => {
      wsRef.current?.disconnect();
      audioQueueRef.current = [];
      audioPlayingRef.current = false;
      void cleanupAudioCapture();
    };
  }, []);

  useEffect(() => {
    if (linkedSessionId) return;
    let active = true;
    skillApi.listSkills()
      .then((result) => { if (active) setSkills(result); })
      .catch(() => { if (active) setSkills([]); });
    return () => { active = false; };
  }, [linkedSessionId]);

  const start = async () => {
    setStarting(true);
    setError('');
    try {
      const existingId = sessionId || linkedSessionId;
      const session = existingId
        ? await voiceInterviewApi.resumeSession(existingId)
        : await voiceInterviewApi.createSession({
            skillId,
            resumeId: Number.isSafeInteger(resumeId) && resumeId > 0 ? resumeId : undefined,
            difficulty: 'mid',
            techEnabled: true,
            projectEnabled: true,
            hrEnabled: true,
            plannedDuration: 20,
          });
      setSessionId(session.sessionId);
      setParams({ session: String(session.sessionId) }, { replace: true });
      const currentPhase = session.currentPhase;
      if (currentPhase === 'INTRO' || currentPhase === 'TECH' || currentPhase === 'PROJECT' || currentPhase === 'HR') {
        setPhase(currentPhase);
      }
      const history = await voiceInterviewApi.getMessages(session.sessionId);
      setMessages(history.flatMap(({ userRecognizedText, aiGeneratedText }) => [
        ...(userRecognizedText ? [{ role: 'user' as const, text: userRecognizedText }] : []),
        ...(aiGeneratedText ? [{ role: 'ai' as const, text: aiGeneratedText }] : []),
      ]));
      const url = new URL(session.webSocketUrl, window.location.origin);
      url.protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      const ws = new VoiceInterviewWebSocket(url.href, {
        onOpen: () => setConnected(true),
        onClose: () => {
          setConnected(false);
          setSubmitting(false);
          setNotice('');
          void cleanupAudioCapture();
        },
        onError: () => setError('语音连接失败'),
        onServerError: (message) => {
          setSubmitting(false);
          setError(message);
        },
        onControl: (action, message) => {
          if (action === 'ended') {
            setConnected(false);
            void cleanupAudioCapture();
          }
          if (action === 'asr_reconnecting') {
            setNotice(message ?? '语音识别连接中断，正在自动恢复...');
            return;
          }
          if (action === 'asr_recovered') {
            setNotice(message ?? '语音识别连接已恢复');
            setTimeout(() => setNotice(''), 2000);
            return;
          }
          if (action === 'asr_reconnect_required') {
            setError(message ?? '语音识别恢复失败，请重新进入会话');
            setNotice('');
            return;
          }
          if (action === 'evaluation_processing') {
            setNotice(message ?? '评估进行中，请稍候');
            return;
          }
          if (action === 'evaluation_pending') {
            setNotice(message ?? '评估任务已提交，等待处理');
            return;
          }
          if (action === 'evaluation_completed') {
            setNotice(message ?? '评估已完成，可查看报告');
            return;
          }
          if (action === 'evaluation_failed') {
            setError(message ?? '评估失败，请重试');
            return;
          }
          if (action === 'pause_timeout_warning') {
            setNotice(message ?? '会话即将超时暂停，请继续作答');
            return;
          }
          if (action === 'pause_timeout') {
            setError(message ?? '会话已超时暂停');
            setConnected(false);
            void cleanupAudioCapture();
            return;
          }
          if (action === 'phase_started') {
            if (message) setNotice(message);
            return;
          }
          if (message) {
            setNotice(message);
          }
        },
        onSubtitle: (text, isFinal) => {
          if (!text.trim()) return;
          setSubtitles((prev) => [...prev.slice(-3), text]);
          if (isFinal) {
            setMessages((prev) => [...prev, { role: 'user', text }]);
            setDraft('');
          }
        },
        onText: (content) => {
          setSubmitting(false);
          setMessages((prev) => [...prev, { role: 'ai', text: content }]);
        },
        onAudio: (base64Wav) => {
          audioQueueRef.current.push(`data:audio/wav;base64,${base64Wav}`);
          void playNextAudioFromQueue();
        },
      });
      wsRef.current = ws;
      ws.connect();
    } catch (e) {
      setError(e instanceof Error ? e.message : '创建语音会话失败');
    } finally {
      setStarting(false);
    }
  };

  const submit = () => {
    if (!connected || submitting || !wsRef.current) return;
    setError('');
    setSubmitting(wsRef.current.submitText(draft.trim()));
  };

  const toggleRecord = async () => {
    if (!wsRef.current) return;
    if (isRecordingRef.current) {
      await cleanupAudioCapture();
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      stream.getAudioTracks().forEach((track) => {
        track.onended = () => {
          setError('麦克风已中断，请检查设备权限后重试');
          void cleanupAudioCapture();
        };
      });
      const audioContext = new AudioContext();
      audioContext.onstatechange = () => {
        if (!isRecordingRef.current) return;
        if (audioContext.state === 'suspended' || audioContext.state === 'closed') {
          setError('录音上下文已中断，请重新开始录音');
          void cleanupAudioCapture();
        }
      };
      const source = audioContext.createMediaStreamSource(stream);
      const processor = audioContext.createScriptProcessor(4096, 1, 1);
      const silenceGain = audioContext.createGain();
      silenceGain.gain.value = 0;

      processor.onaudioprocess = (event) => {
        if (!isRecordingRef.current || audioPlayingRef.current || !wsRef.current) return;
        const input = event.inputBuffer.getChannelData(0);
        const downsampled = downsampleAudio(input, audioContext.sampleRate, TARGET_SAMPLE_RATE);
        const pcmBytes = float32ToPcm16(downsampled);
        wsRef.current.sendAudio(bytesToBase64(pcmBytes));
      };

      source.connect(processor);
      processor.connect(silenceGain);
      silenceGain.connect(audioContext.destination);

      audioContextRef.current = audioContext;
      sourceRef.current = source;
      processorRef.current = processor;
      silenceGainRef.current = silenceGain;
      mediaStreamRef.current = stream;
      isRecordingRef.current = true;
      setRecording(true);
    } catch {
      setError('无法访问麦克风');
    }
  };

  const finish = async () => {
    if (!sessionId) return;
    await cleanupAudioCapture();
    setNotice('');
    try {
      await voiceInterviewApi.endSession(sessionId);
      wsRef.current?.disconnect();
      navigate(`/voice-interview/${sessionId}/evaluation`);
    } catch (err) {
      setError(err instanceof Error ? err.message : '结束面试失败');
    }
  };

  const startPhase = (target: 'INTRO' | 'TECH' | 'PROJECT' | 'HR') => {
    if (!wsRef.current || !connected) return;
    setPhase(target);
    wsRef.current.startPhase(target);
  };

  const playNextAudioFromQueue = async () => {
    if (audioPlayingRef.current) return;
    const next = audioQueueRef.current.shift();
    if (!next) return;

    audioPlayingRef.current = true;
    try {
      await playAudio(next);
    } catch {
      setError('语音播放失败，请检查浏览器自动播放设置');
    } finally {
      audioPlayingRef.current = false;
      if (audioQueueRef.current.length > 0) {
        void playNextAudioFromQueue();
      }
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h1 className="text-2xl font-bold text-slate-800 dark:text-white">语音模拟面试</h1>
        {!connected && (
          <button onClick={start} disabled={starting} className="px-4 py-2 rounded-lg bg-primary-500 text-white">
            {starting ? <Loader2 className="w-4 h-4 animate-spin" /> : <span className="inline-flex items-center gap-1"><PlayCircle className="w-4 h-4" />{sessionId || linkedSessionId ? '继续面试' : '开始'}</span>}
          </button>
        )}
      </div>

      {!sessionId && !linkedSessionId && skills.length > 0 && (
        <label className="flex items-center gap-3 text-sm">
          面试方向
          <select value={skillId} onChange={(event) => setSkillId(event.target.value)} disabled={starting}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-slate-800 dark:border-slate-600 dark:bg-slate-800 dark:text-white">
            {skills.map((skill) => <option key={skill.id} value={skill.id}>{skill.name}</option>)}
          </select>
        </label>
      )}

      {error && <div className="px-3 py-2 rounded-lg bg-red-50 text-red-600 dark:bg-red-900/20 dark:text-red-300">{error}</div>}
      {notice && <div className="px-3 py-2 rounded-lg bg-amber-50 text-amber-700 dark:bg-amber-900/20 dark:text-amber-200">{notice}</div>}
      <div className="text-sm text-slate-500 dark:text-slate-400">状态：{connected ? '已连接' : '未连接'}</div>

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4">
          <h2 className="font-semibold mb-2 text-slate-800 dark:text-white">实时字幕</h2>
          <div className="mb-3 flex flex-wrap gap-2">
            {(['INTRO', 'TECH', 'PROJECT', 'HR'] as const).map((p) => (
              <button
                key={p}
                onClick={() => startPhase(p)}
                disabled={!connected}
                className={`px-2.5 py-1 rounded-md text-xs border ${
                  phase === p
                    ? 'bg-primary-500 text-white border-primary-500'
                    : 'border-slate-200 dark:border-slate-600 text-slate-600 dark:text-slate-300'
                }`}
              >
                {p}
              </button>
            ))}
          </div>
          <div className="min-h-24 text-sm text-slate-700 dark:text-slate-200 space-y-1">
            {subtitles.map((s, i) => <p key={i}>{s}</p>)}
            {subtitles.length === 0 && <p className="text-slate-400">等待语音输入...</p>}
          </div>
          <div className="mt-3 flex gap-2">
            <button onClick={toggleRecord} disabled={!connected} className="px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600">
              <span className="inline-flex items-center gap-1"><Mic className="w-4 h-4" />{recording ? '停止录音' : '开始录音'}</span>
            </button>
          </div>
        </div>

        <div className="bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl p-4">
          <h2 className="font-semibold mb-2 text-slate-800 dark:text-white">对话</h2>
          <div className="h-56 overflow-auto space-y-2 text-sm">
            {messages.map((m, i) => (
              <div key={i} className={m.role === 'ai' ? 'text-slate-700 dark:text-slate-200' : 'text-primary-600 dark:text-primary-300'}>
                <span className="font-medium">{m.role === 'ai' ? '面试官' : '我'}：</span>{m.text}
              </div>
            ))}
          </div>
          <div className="mt-3 flex gap-2">
            <input
              value={draft}
              onChange={(e) => setDraft(e.target.value)}
              placeholder="也可直接输入文本回答"
              className="flex-1 px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900"
            />
            <button onClick={submit} disabled={!connected || submitting} className="px-3 py-2 rounded-lg bg-primary-500 text-white">
              {submitting ? '提交中…' : draft.trim() ? '提交回答' : '提交语音'}
            </button>
          </div>
        </div>
      </div>

      {sessionId && (
        <button onClick={finish} className="px-4 py-2 rounded-lg bg-red-500 text-white inline-flex items-center gap-1">
          <PhoneOff className="w-4 h-4" />结束并生成评估
        </button>
      )}
    </div>
  );
}

function downsampleAudio(input: Float32Array, inputSampleRate: number, targetSampleRate: number): Float32Array {
  if (inputSampleRate === targetSampleRate) {
    return input;
  }
  const ratio = inputSampleRate / targetSampleRate;
  const newLength = Math.round(input.length / ratio);
  const output = new Float32Array(newLength);

  let outputOffset = 0;
  let inputOffset = 0;
  while (outputOffset < newLength) {
    const nextInputOffset = Math.round((outputOffset + 1) * ratio);
    let sum = 0;
    let count = 0;
    for (let i = inputOffset; i < nextInputOffset && i < input.length; i++) {
      sum += input[i];
      count++;
    }
    output[outputOffset] = count > 0 ? sum / count : 0;
    outputOffset++;
    inputOffset = nextInputOffset;
  }
  return output;
}

function float32ToPcm16(float32: Float32Array): Uint8Array {
  const buffer = new ArrayBuffer(float32.length * 2);
  const view = new DataView(buffer);
  for (let i = 0; i < float32.length; i++) {
    const s = Math.max(-1, Math.min(1, float32[i]));
    view.setInt16(i * 2, s < 0 ? s * 0x8000 : s * 0x7fff, true);
  }
  return new Uint8Array(buffer);
}

function bytesToBase64(bytes: Uint8Array): string {
  const chunkSize = 0x8000;
  let binary = '';
  for (let i = 0; i < bytes.length; i += chunkSize) {
    const chunk = bytes.subarray(i, i + chunkSize);
    binary += String.fromCharCode(...chunk);
  }
  return btoa(binary);
}

function playAudio(src: string): Promise<void> {
  return new Promise((resolve, reject) => {
    const audio = new Audio(src);
    audio.onended = () => resolve();
    audio.onerror = () => reject(new Error('audio play failed'));
    audio.play().catch(reject);
  });
}
