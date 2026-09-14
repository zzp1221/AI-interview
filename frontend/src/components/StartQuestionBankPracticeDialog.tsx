import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { LoaderCircle, X } from 'lucide-react';
import { historyApi, type ResumeListItem } from '../api/history';
import { knowledgeBaseQuestionsApi } from '../api/knowledgeBaseQuestions';
import { createRequestId } from '../utils/requestId';

interface StartQuestionBankPracticeDialogProps {
  knowledgeBaseId: number;
  questionIds: number[];
  onClose: () => void;
  onStart: (resumeId: number, sessionId: string) => void;
}

export default function StartQuestionBankPracticeDialog({
  knowledgeBaseId, questionIds, onClose, onStart,
}: StartQuestionBankPracticeDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const pendingRequest = useRef<{ resumeId: number; id: string }>();
  const submitting = useRef(false);
  const [resumes, setResumes] = useState<ResumeListItem[]>([]);
  const [resumeId, setResumeId] = useState<number>();
  const [loading, setLoading] = useState(true);
  const [starting, setStarting] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    dialogRef.current?.showModal();
    let active = true;
    historyApi.getResumes().then(items => {
      if (!active) return;
      setResumes(items);
      setResumeId(items[0]?.id);
    }).catch(loadError => {
      if (active) setError(loadError instanceof Error ? loadError.message : '简历读取失败');
    }).finally(() => {
      if (active) setLoading(false);
    });
    return () => { active = false; };
  }, []);

  const start = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!resumeId || submitting.current) return;
    submitting.current = true;
    setStarting(true);
    setError('');
    try {
      if (pendingRequest.current?.resumeId !== resumeId) {
        pendingRequest.current = { resumeId, id: createRequestId() };
      }
      const session = await knowledgeBaseQuestionsApi.startPractice(
        knowledgeBaseId, resumeId, questionIds, pendingRequest.current.id,
      );
      onStart(resumeId, session.sessionId);
    } catch (startError) {
      setError(startError instanceof Error ? startError.message : '练习创建失败，请重试');
    } finally {
      submitting.current = false;
      setStarting(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby="question-bank-practice-title"
      className="m-auto w-[calc(100%-2rem)] max-w-md rounded-2xl border border-slate-200 bg-white p-6 text-slate-900 shadow-xl backdrop:bg-slate-950/45 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100"
      onCancel={event => { event.preventDefault(); if (!submitting.current) onClose(); }}
    >
      <form onSubmit={event => void start(event)}>
        <div className="mb-5 flex items-start justify-between gap-3">
          <div>
            <h2 id="question-bank-practice-title" className="text-lg font-semibold">开始题库练习</h2>
            <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">已选 {questionIds.length} 题。完成后可在所选简历的面试记录查看报告。</p>
          </div>
          <button type="button" onClick={onClose} disabled={starting} aria-label="关闭" className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 disabled:opacity-50 dark:hover:bg-slate-700"><X className="h-5 w-5" /></button>
        </div>
        {error && <p role="alert" className="mb-3 text-sm text-red-600 dark:text-red-300">{error}</p>}
        {loading ? (
          <p className="flex items-center gap-2 text-sm text-slate-500"><LoaderCircle className="h-4 w-4 animate-spin" />正在读取简历</p>
        ) : resumes.length ? (
          <label className="block text-sm font-medium">
            关联简历
            <select value={resumeId ?? ''} onChange={event => setResumeId(Number(event.target.value))} disabled={starting} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal dark:border-slate-600 dark:bg-slate-700">
              {resumes.map(resume => <option key={resume.id} value={resume.id}>{resume.filename}</option>)}
            </select>
          </label>
        ) : !error && <Link to="/upload" className="text-sm font-medium text-primary-600 hover:text-primary-700">请先上传一份简历</Link>}
        <div className="mt-6 flex justify-end gap-2">
          <button type="button" onClick={onClose} disabled={starting} className="rounded-lg px-4 py-2 text-sm text-slate-500 hover:bg-slate-100 disabled:opacity-50 dark:hover:bg-slate-700">取消</button>
          <button disabled={!resumeId || starting} className="inline-flex items-center gap-2 rounded-lg bg-primary-600 px-4 py-2 text-sm font-medium text-white hover:bg-primary-700 disabled:opacity-50">
            {starting && <LoaderCircle className="h-4 w-4 animate-spin" />}开始练习
          </button>
        </div>
      </form>
    </dialog>
  );
}
