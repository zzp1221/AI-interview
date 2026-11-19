import { CalendarClock, MessageSquareText, Mic, X } from 'lucide-react';

interface UnifiedInterviewModalProps {
  open: boolean;
  resumeReady: boolean;
  onClose: () => void;
  onStartText: () => void;
  onStartVoice: () => void;
  onOpenSchedule: () => void;
}

export default function UnifiedInterviewModal({
  open,
  resumeReady,
  onClose,
  onStartText,
  onStartVoice,
  onOpenSchedule,
}: UnifiedInterviewModalProps) {
  if (!open) return null;

  return (
    <div className="fixed inset-0 z-[70] bg-slate-950/55 flex items-center justify-center p-4">
      <div role="dialog" aria-modal="true" aria-labelledby="start-interview-title"
        className="w-full max-w-xl rounded-2xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 shadow-xl">
        <div className="px-5 py-4 border-b border-slate-100 dark:border-slate-700 flex items-center justify-between">
          <div>
            <h2 id="start-interview-title" className="text-lg font-semibold text-slate-800 dark:text-white">开始模拟面试</h2>
            <p className="text-sm text-slate-500 dark:text-slate-400 mt-0.5">请选择启动方式</p>
          </div>
          <button
            onClick={onClose}
            type="button"
            aria-label="关闭"
            className="w-8 h-8 rounded-md border border-slate-200 dark:border-slate-600 flex items-center justify-center text-slate-500 dark:text-slate-300"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
        <div className="p-5 grid grid-cols-1 sm:grid-cols-3 gap-3">
          <button
            onClick={onStartText}
            disabled={!resumeReady}
            className="p-4 rounded-xl border border-slate-200 dark:border-slate-600 text-left disabled:opacity-60"
          >
            <MessageSquareText className="w-5 h-5 text-primary-500 mb-2" />
            <div className="font-medium text-slate-800 dark:text-white">文字面试</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">
              {resumeReady ? '基于当前简历进入' : '请从简历详情进入'}
            </div>
          </button>
          <button
            onClick={onStartVoice}
            className="p-4 rounded-xl border border-slate-200 dark:border-slate-600 text-left"
          >
            <Mic className="w-5 h-5 text-primary-500 mb-2" />
            <div className="font-medium text-slate-800 dark:text-white">语音面试</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">实时语音问答与评估</div>
          </button>
          <button
            onClick={onOpenSchedule}
            className="p-4 rounded-xl border border-slate-200 dark:border-slate-600 text-left"
          >
            <CalendarClock className="w-5 h-5 text-primary-500 mb-2" />
            <div className="font-medium text-slate-800 dark:text-white">面试日程</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">管理安排与状态</div>
          </button>
        </div>
      </div>
    </div>
  );
}
