import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { voiceInterviewApi, type VoiceEvaluationDetail } from '../api/voiceInterview';
import { ArrowLeft, Loader2, RefreshCw } from 'lucide-react';

export default function VoiceInterviewEvaluationPage() {
  const { sessionId } = useParams<{ sessionId: string }>();
  const navigate = useNavigate();
  const [loading, setLoading] = useState(true);
  const [status, setStatus] = useState<string | null>(null);
  const [error, setError] = useState('');
  const [detail, setDetail] = useState<VoiceEvaluationDetail | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [canRetry, setCanRetry] = useState(false);

  useEffect(() => {
    if (!sessionId) return;
    let cancelled = false;
    let timer: number | undefined;
    setLoading(true);
    setError('');
    setCanRetry(false);
    setDetail(null);

    const poll = async () => {
      try {
        const result = await voiceInterviewApi.getEvaluation(Number(sessionId));
        if (cancelled) return;
        setStatus(result.evaluateStatus ?? null);
        if (result.evaluateStatus === 'COMPLETED' && result.evaluation) {
          setDetail(result.evaluation);
          setLoading(false);
          return;
        }
        if (result.evaluateStatus === 'FAILED') {
          setError(result.evaluateError ?? '评估失败');
          setCanRetry(true);
          setLoading(false);
          return;
        }
        if (!result.evaluateStatus) {
          setError('尚未生成评估报告');
          setCanRetry(true);
          setLoading(false);
          return;
        }
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : '读取评估失败');
          setLoading(false);
        }
        return;
      }
      timer = window.setTimeout(poll, 2500);
    };

    void poll();
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [sessionId, attempt]);

  const retry = async () => {
    if (!sessionId) return;
    setLoading(true);
    setError('');
    try {
      if (canRetry) {
        await voiceInterviewApi.generateEvaluation(Number(sessionId));
      }
      setAttempt((count) => count + 1);
    } catch (err) {
      setError(err instanceof Error ? err.message : '触发评估失败');
      setLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="min-h-[40vh] flex items-center justify-center text-slate-600 dark:text-slate-300">
        <Loader2 className="w-5 h-5 animate-spin mr-2" />
        {status === 'PROCESSING' ? '正在评估语音面试...' : '准备评估中...'}
      </div>
    );
  }

  if (error) {
    return (
      <div className="space-y-4">
        <button onClick={() => navigate('/interviews')} className="inline-flex items-center gap-1 text-slate-500 hover:text-slate-700">
          <ArrowLeft className="w-4 h-4" /> 返回
        </button>
        <div className="p-4 rounded-xl bg-red-50 text-red-600 dark:bg-red-900/20 dark:text-red-300">{error}</div>
        <button onClick={retry} className="px-4 py-2 rounded-lg bg-primary-500 text-white inline-flex items-center gap-1">
          <RefreshCw className="w-4 h-4" /> 重试
        </button>
      </div>
    );
  }

  if (!detail) return null;

  return (
    <div className="space-y-4">
      <button onClick={() => navigate('/interviews')} className="inline-flex items-center gap-1 text-slate-500 hover:text-slate-700">
        <ArrowLeft className="w-4 h-4" /> 返回
      </button>
      <h1 className="text-2xl font-bold text-slate-800 dark:text-white">语音面试评估报告</h1>

      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <div className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800">
          <div className="text-sm text-slate-500">综合得分</div>
          <div className="text-3xl font-bold text-primary-500">{detail.overallScore}</div>
        </div>
        <div className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800">
          <div className="text-sm text-slate-500">问答数量</div>
          <div className="text-3xl font-bold text-slate-800 dark:text-white">{detail.totalQuestions}</div>
        </div>
        <div className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800">
          <div className="text-sm text-slate-500">总体反馈</div>
          <div className="text-sm text-slate-700 dark:text-slate-200 mt-1">{detail.overallFeedback}</div>
        </div>
      </div>

      <div className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 space-y-2">
        <div className="font-semibold text-slate-800 dark:text-white">优势</div>
        {detail.strengths.map((s, i) => <div key={i} className="text-sm text-slate-700 dark:text-slate-200">- {s}</div>)}
      </div>

      <div className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 space-y-2">
        <div className="font-semibold text-slate-800 dark:text-white">改进建议</div>
        {detail.improvements.map((s, i) => <div key={i} className="text-sm text-slate-700 dark:text-slate-200">- {s}</div>)}
      </div>

      {detail.answers.length > 0 && (
        <section className="space-y-3">
          <h2 className="font-semibold text-slate-800 dark:text-white">逐题评估</h2>
          {detail.answers.map((answer) => (
            <article key={answer.questionIndex} className="p-4 rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 space-y-2 text-sm">
              <h3 className="font-medium text-slate-800 dark:text-white">{answer.question}</h3>
              <p className="text-primary-500">{answer.score} 分 · {answer.category}</p>
              <p>{answer.userAnswer}</p>
              <p>{answer.feedback}</p>
              {answer.referenceAnswer && (
                <details>
                  <summary className="cursor-pointer">参考答案</summary>
                  <p className="whitespace-pre-wrap mt-2">{answer.referenceAnswer}</p>
                </details>
              )}
            </article>
          ))}
        </section>
      )}
    </div>
  );
}

