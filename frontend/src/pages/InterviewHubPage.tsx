import { useEffect, useState } from 'react';
import { useLocation, useNavigate, useParams } from 'react-router-dom';
import { CalendarClock, Mic, MessageSquareText } from 'lucide-react';
import { historyApi } from '../api/history';
import { voiceInterviewApi, type SessionMeta } from '../api/voiceInterview';
import UnifiedInterviewModal from '../components/UnifiedInterviewModal';

export default function InterviewHubPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const { resumeId } = useParams<{ resumeId?: string }>();
  const [resumeText, setResumeText] = useState<string>('');
  const [loading, setLoading] = useState<boolean>(false);
  const [startDialogOpen, setStartDialogOpen] = useState<boolean>(false);
  const [voiceSessions, setVoiceSessions] = useState<SessionMeta[]>([]);
  const [voiceHistoryError, setVoiceHistoryError] = useState('');

  useEffect(() => {
    const stateText = (location.state as { resumeText?: string } | null)?.resumeText;
    const openStartDialog = (location.state as { openStartDialog?: boolean } | null)?.openStartDialog;
    if (openStartDialog) {
      setStartDialogOpen(true);
    }
    if (stateText) {
      setResumeText(stateText);
      return;
    }
    if (!resumeId) {
      setResumeText('');
      return;
    }
    let active = true;
    setLoading(true);
    historyApi
      .getResumeDetail(Number(resumeId))
      .then((detail) => { if (active) setResumeText(detail.resumeText || ''); })
      .catch(() => { if (active) setResumeText(''); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [location.state, resumeId]);

  useEffect(() => {
    let active = true;
    voiceInterviewApi.getAllSessions()
      .then((sessions) => { if (active) setVoiceSessions(sessions.slice(0, 6)); })
      .catch(() => { if (active) setVoiceHistoryError('暂时无法读取语音面试记录'); });
    return () => { active = false; };
  }, []);

  const startTextInterview = () => {
    if (!resumeId) {
      navigate('/history');
      return;
    }
    navigate(`/interview/${resumeId}`, { state: { resumeText } });
  };

  const startVoiceInterview = () => {
    navigate(resumeId ? `/voice-interview?resume=${encodeURIComponent(resumeId)}` : '/voice-interview');
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-800 dark:text-white">面试中心</h1>
        <p className="text-slate-500 dark:text-slate-400 mt-1">
          统一进入文字面试、语音面试与面试日程管理
        </p>
      </div>

      {loading && (
        <div className="rounded-lg border border-slate-200 dark:border-slate-700 p-4 text-slate-500 dark:text-slate-400">
          正在加载简历内容...
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <button
          onClick={() => setStartDialogOpen(true)}
          className="text-left p-5 rounded-xl border border-primary-300 dark:border-primary-700 bg-primary-50 dark:bg-primary-900/20 hover:border-primary-400"
        >
          <MessageSquareText className="w-6 h-6 text-primary-500 mb-3" />
          <div className="font-semibold text-slate-800 dark:text-white">开始模拟面试</div>
          <div className="text-sm text-slate-500 dark:text-slate-400 mt-1">
            选择面试方式和方向
          </div>
        </button>

        <button
          onClick={startTextInterview}
          className="text-left p-5 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 hover:border-primary-400"
        >
          <MessageSquareText className="w-6 h-6 text-primary-500 mb-3" />
          <div className="font-semibold text-slate-800 dark:text-white">文字面试</div>
          <div className="text-sm text-slate-500 dark:text-slate-400 mt-1">
            {resumeId ? '使用当前简历进入文字模拟面试' : '从简历库选择一份简历'}
          </div>
        </button>

        <button
          onClick={startVoiceInterview}
          className="text-left p-5 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 hover:border-primary-400"
        >
          <Mic className="w-6 h-6 text-primary-500 mb-3" />
          <div className="font-semibold text-slate-800 dark:text-white">语音面试</div>
          <div className="text-sm text-slate-500 dark:text-slate-400 mt-1">
            进入实时语音问答并自动生成评估报告
          </div>
        </button>

        <button
          onClick={() => navigate('/interview-schedule')}
          className="text-left p-5 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 hover:border-primary-400"
        >
          <CalendarClock className="w-6 h-6 text-primary-500 mb-3" />
          <div className="font-semibold text-slate-800 dark:text-white">面试日程</div>
          <div className="text-sm text-slate-500 dark:text-slate-400 mt-1">
            管理面试安排、状态与邀约解析
          </div>
        </button>
      </div>

      {voiceHistoryError && <p role="status" className="text-sm text-slate-500">{voiceHistoryError}</p>}
      {voiceSessions.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-semibold">最近语音面试</h2>
          <ul className="divide-y divide-slate-200 rounded-xl border border-slate-200 dark:divide-slate-700 dark:border-slate-700">
            {voiceSessions.map((session) => {
              const completed = session.status === 'COMPLETED';
              return (
                <li key={session.sessionId} className="flex items-center justify-between gap-3 px-4 py-3">
                  <span>{session.roleType} · {session.messageCount} 条对话</span>
                  <button
                    type="button"
                    className="text-primary-500 hover:underline"
                    onClick={() => navigate(completed
                      ? `/voice-interview/${session.sessionId}/evaluation`
                      : `/voice-interview?session=${session.sessionId}`)}
                  >
                    {completed ? '查看评估' : '继续面试'}
                  </button>
                </li>
              );
            })}
          </ul>
        </section>
      )}

      {startDialogOpen && (
        <UnifiedInterviewModal
          open={startDialogOpen}
          resumeReady={!!resumeId}
          onClose={() => setStartDialogOpen(false)}
          onStartText={() => {
            setStartDialogOpen(false);
            startTextInterview();
          }}
          onStartVoice={() => {
            setStartDialogOpen(false);
            startVoiceInterview();
          }}
          onOpenSchedule={() => {
            setStartDialogOpen(false);
            navigate('/interview-schedule');
          }}
        />
      )}
    </div>
  );
}
