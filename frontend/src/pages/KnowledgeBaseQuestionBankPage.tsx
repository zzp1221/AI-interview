import { useCallback, useEffect, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import {
  Archive,
  ArrowLeft,
  Check,
  Eye,
  EyeOff,
  FileQuestion,
  LoaderCircle,
  Play,
  Pencil,
  Plus,
  RefreshCw,
  Sparkles,
  Trash2,
  X,
} from 'lucide-react';
import {
  knowledgeBaseQuestionsApi,
  type KnowledgeBaseQuestion,
  type KnowledgeBaseQuestionStatus,
  type QuestionGenerationJob,
} from '../api/knowledgeBaseQuestions';
import StartQuestionBankPracticeDialog from '../components/StartQuestionBankPracticeDialog';

interface KnowledgeBaseQuestionBankPageProps {
  knowledgeBaseId: number;
  knowledgeBaseName: string;
  onBack: () => void;
  onPracticeStarted: (resumeId: number, sessionId: string) => void;
}

const statusLabels: Record<KnowledgeBaseQuestionStatus, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  ARCHIVED: '已归档',
};

const difficultyLabels = { junior: '初级', mid: '中级', senior: '高级' } as const;
type EditValues = {
  question: string;
  category: string;
  difficulty: KnowledgeBaseQuestion['difficulty'];
  referenceAnswer: string;
};

export default function KnowledgeBaseQuestionBankPage({
  knowledgeBaseId,
  knowledgeBaseName,
  onBack,
  onPracticeStarted,
}: KnowledgeBaseQuestionBankPageProps) {
  const [questions, setQuestions] = useState<KnowledgeBaseQuestion[]>([]);
  const [status, setStatus] = useState<KnowledgeBaseQuestionStatus | ''>('');
  const [keyword, setKeyword] = useState('');
  const [searchInput, setSearchInput] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [job, setJob] = useState<QuestionGenerationJob | null>(null);
  const [showGenerate, setShowGenerate] = useState(false);
  const [questionCount, setQuestionCount] = useState(10);
  const [difficulty, setDifficulty] = useState<'junior' | 'mid' | 'senior'>('mid');
  const [editingQuestion, setEditingQuestion] = useState<KnowledgeBaseQuestion | null>(null);
  const [editValues, setEditValues] = useState<EditValues>({
    question: '', category: '', difficulty: 'mid', referenceAnswer: '',
  });
  const [revealedIds, setRevealedIds] = useState<Set<number>>(new Set());
  const [saving, setSaving] = useState(false);
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set());
  const [showPractice, setShowPractice] = useState(false);

  const loadQuestions = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const result = await knowledgeBaseQuestionsApi.list(
        knowledgeBaseId,
        status || undefined,
        keyword || undefined,
      );
      setQuestions(result);
    } catch (loadError) {
      setError(loadError instanceof Error ? loadError.message : '题目加载失败，请重试');
    } finally {
      setLoading(false);
    }
  }, [knowledgeBaseId, keyword, status]);

  useEffect(() => {
    void loadQuestions();
  }, [loadQuestions]);

  useEffect(() => {
    let active = true;
    setJob(null);
    knowledgeBaseQuestionsApi.getLatestJob(knowledgeBaseId).then(latest => {
      if (active) setJob(latest);
    }).catch(() => {
      // The question list remains available when the job status cannot be read.
    });
    return () => { active = false; };
  }, [knowledgeBaseId]);

  useEffect(() => {
    if (!job || (job.status !== 'PENDING' && job.status !== 'PROCESSING')) return;
    let active = true;
    const timer = window.setInterval(() => {
      knowledgeBaseQuestionsApi.getJob(job.id).then(nextJob => {
        if (!active) return;
        setJob(nextJob);
        if (nextJob.status === 'COMPLETED') void loadQuestions();
      }).catch(pollError => {
        if (active) setError(pollError instanceof Error ? pollError.message : '生成状态读取失败');
      });
    }, 2000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [job, loadQuestions]);

  const handleGenerate = async () => {
    setSaving(true);
    setError('');
    try {
      const nextJob = await knowledgeBaseQuestionsApi.generate(knowledgeBaseId, questionCount, difficulty);
      setJob(nextJob);
      setShowGenerate(false);
    } catch (generateError) {
      setError(generateError instanceof Error ? generateError.message : '题目生成任务提交失败');
    } finally {
      setSaving(false);
    }
  };

  const handleEdit = (question: KnowledgeBaseQuestion) => {
    setEditingQuestion(question);
    setEditValues({
      question: question.question,
      category: question.category,
      difficulty: question.difficulty,
      referenceAnswer: question.referenceAnswer ?? '',
    });
  };

  const handleSave = async () => {
    if (!editingQuestion) return;
    setSaving(true);
    setError('');
    try {
      await knowledgeBaseQuestionsApi.update(editingQuestion.id, {
        ...editValues,
        question: editValues.question.trim(),
        category: editValues.category.trim(),
        referenceAnswer: editValues.referenceAnswer.trim(),
      });
      setEditingQuestion(null);
      await loadQuestions();
    } catch (saveError) {
      setError(saveError instanceof Error ? saveError.message : '题目保存失败，请重试');
    } finally {
      setSaving(false);
    }
  };

  const handleStatusChange = async (question: KnowledgeBaseQuestion) => {
    const nextStatus: KnowledgeBaseQuestionStatus = question.status === 'PUBLISHED'
      ? 'ARCHIVED'
      : 'PUBLISHED';
    setError('');
    try {
      await knowledgeBaseQuestionsApi.updateStatus(question.id, nextStatus);
      if (nextStatus === 'ARCHIVED') removeSelectedQuestion(question.id);
      await loadQuestions();
    } catch (statusError) {
      setError(statusError instanceof Error ? statusError.message : '题目状态更新失败');
    }
  };

  const handleRestore = async (question: KnowledgeBaseQuestion) => {
    setError('');
    try {
      await knowledgeBaseQuestionsApi.updateStatus(question.id, 'DRAFT');
      await loadQuestions();
    } catch (statusError) {
      setError(statusError instanceof Error ? statusError.message : '题目状态更新失败');
    }
  };

  const handleDelete = async (question: KnowledgeBaseQuestion) => {
    if (!window.confirm('确定删除这道题目吗？此操作无法撤销。')) return;
    setError('');
    try {
      await knowledgeBaseQuestionsApi.delete(question.id);
      removeSelectedQuestion(question.id);
      await loadQuestions();
    } catch (deleteError) {
      setError(deleteError instanceof Error ? deleteError.message : '题目删除失败');
    }
  };

  const toggleReveal = (questionId: number) => {
    setRevealedIds(previous => {
      const next = new Set(previous);
      if (next.has(questionId)) next.delete(questionId);
      else next.add(questionId);
      return next;
    });
  };

  const removeSelectedQuestion = (questionId: number) => {
    setSelectedIds(previous => {
      const next = new Set(previous);
      next.delete(questionId);
      return next;
    });
  };

  const togglePracticeQuestion = (questionId: number) => {
    setSelectedIds(previous => {
      const next = new Set(previous);
      if (next.has(questionId)) next.delete(questionId);
      else if (next.size < 20) next.add(questionId);
      return next;
    });
  };

  const isGenerating = job?.status === 'PENDING' || job?.status === 'PROCESSING';

  return (
    <div className="mx-auto max-w-6xl px-4 pb-12 pt-8">
      <button onClick={onBack} className="mb-6 inline-flex items-center gap-2 text-sm text-slate-500 hover:text-primary-600">
        <ArrowLeft className="h-4 w-4" /> 返回知识库
      </button>

      <header className="mb-7 flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="mb-2 text-sm font-medium text-primary-600">知识库题库</p>
          <h1 className="text-2xl font-semibold text-slate-900 dark:text-white">{knowledgeBaseName}</h1>
          <p className="mt-2 text-sm text-slate-500 dark:text-slate-400">生成后先检查题目与参考答案，再发布到练习题库。</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            onClick={() => setShowPractice(true)}
            disabled={!selectedIds.size}
            className="inline-flex items-center gap-2 rounded-xl border border-primary-200 px-4 py-2.5 text-sm font-medium text-primary-700 transition hover:bg-primary-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-primary-800 dark:text-primary-300 dark:hover:bg-primary-900/30"
          >
            <Play className="h-4 w-4" /> 练习所选{selectedIds.size ? ` (${selectedIds.size}/20)` : ''}
          </button>
          <button
            onClick={() => setShowGenerate(true)}
            disabled={isGenerating}
            className="inline-flex items-center gap-2 rounded-xl bg-primary-600 px-4 py-2.5 text-sm font-medium text-white shadow-sm transition hover:bg-primary-700 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {isGenerating ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <Sparkles className="h-4 w-4" />}
            {isGenerating ? '正在生成' : '生成题目'}
          </button>
        </div>
      </header>

      {job && (
        <div className={`mb-5 flex items-start gap-3 rounded-xl border p-4 ${job.status === 'FAILED'
          ? 'border-red-200 bg-red-50 text-red-800 dark:border-red-900 dark:bg-red-950/30 dark:text-red-200'
          : 'border-primary-100 bg-primary-50 text-primary-900 dark:border-primary-900 dark:bg-primary-950/30 dark:text-primary-100'
        }`}>
          {isGenerating ? <LoaderCircle className="mt-0.5 h-4 w-4 animate-spin" /> : <Check className="mt-0.5 h-4 w-4" />}
          <div className="min-w-0 flex-1 text-sm">
            <p className="font-medium">
              {job.status === 'PENDING' && '题目生成任务已排队'}
              {job.status === 'PROCESSING' && '正在生成题目，完成后会加入草稿列表'}
              {job.status === 'COMPLETED' && `已生成 ${job.generatedCount} 道草稿题目`}
              {job.status === 'FAILED' && '题目生成失败'}
            </p>
            {job.status === 'FAILED' && job.errorMessage && <p className="mt-1">{job.errorMessage}</p>}
          </div>
          {!isGenerating && <button onClick={() => setJob(null)} aria-label="关闭状态" className="rounded p-1 opacity-70 hover:opacity-100"><X className="h-4 w-4" /></button>}
        </div>
      )}

      {error && <div role="alert" className="mb-5 rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900 dark:bg-red-950/30 dark:text-red-200">{error}</div>}

      <section className="rounded-2xl border border-slate-200 bg-white shadow-sm dark:border-slate-700 dark:bg-slate-800">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 p-4 dark:border-slate-700">
          <div className="flex flex-wrap items-center gap-2">
            <select
              value={status}
              onChange={event => setStatus(event.target.value as KnowledgeBaseQuestionStatus | '')}
              className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm text-slate-700 dark:border-slate-600 dark:bg-slate-700 dark:text-slate-100"
            >
              <option value="">全部状态</option>
              <option value="DRAFT">草稿</option>
              <option value="PUBLISHED">已发布</option>
              <option value="ARCHIVED">已归档</option>
            </select>
            <form onSubmit={event => { event.preventDefault(); setKeyword(searchInput.trim()); }} className="flex gap-2">
              <input
                value={searchInput}
                onChange={event => setSearchInput(event.target.value)}
                placeholder="搜索题目"
                className="w-48 rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 outline-none focus:border-primary-400 dark:border-slate-600 dark:bg-slate-700 dark:text-white"
              />
              <button className="rounded-lg border border-slate-200 px-3 py-2 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-700">搜索</button>
            </form>
          </div>
          <button onClick={() => void loadQuestions()} className="inline-flex items-center gap-2 rounded-lg px-3 py-2 text-sm text-slate-500 hover:bg-slate-50 dark:hover:bg-slate-700">
            <RefreshCw className="h-4 w-4" /> 刷新
          </button>
        </div>

        <div className="divide-y divide-slate-100 dark:divide-slate-700">
          {loading ? (
            <div className="flex justify-center py-16 text-slate-400"><LoaderCircle className="h-6 w-6 animate-spin" /></div>
          ) : questions.length === 0 ? (
            <div className="px-6 py-16 text-center">
              <FileQuestion className="mx-auto mb-3 h-10 w-10 text-slate-300 dark:text-slate-600" />
              <p className="text-sm font-medium text-slate-700 dark:text-slate-200">还没有题目</p>
              <p className="mt-1 text-sm text-slate-500">从完成向量化的知识库片段生成一批草稿。</p>
              <button onClick={() => setShowGenerate(true)} className="mt-4 inline-flex items-center gap-2 text-sm font-medium text-primary-600 hover:text-primary-700">
                <Plus className="h-4 w-4" /> 生成第一批题目
              </button>
            </div>
          ) : questions.map(question => {
            const revealed = revealedIds.has(question.id);
            return (
              <article key={question.id} className="px-5 py-5 sm:px-6">
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div className="min-w-0 flex-1">
                    <div className="mb-2 flex flex-wrap items-center gap-2">
                      <span className={`rounded-full px-2.5 py-1 text-xs font-medium ${question.status === 'PUBLISHED'
                        ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300'
                        : question.status === 'ARCHIVED'
                          ? 'bg-slate-100 text-slate-600 dark:bg-slate-700 dark:text-slate-300'
                          : 'bg-amber-50 text-amber-700 dark:bg-amber-950/30 dark:text-amber-300'
                      }`}>{statusLabels[question.status]}</span>
                      <span className="rounded-full bg-slate-100 px-2.5 py-1 text-xs text-slate-600 dark:bg-slate-700 dark:text-slate-300">{question.category}</span>
                      <span className="text-xs text-slate-400">{difficultyLabels[question.difficulty]}</span>
                    </div>
                    <h2 className="whitespace-pre-wrap text-base font-medium leading-7 text-slate-900 dark:text-white">{question.question}</h2>
                    {question.status === 'PUBLISHED' && (
                      <label className="mt-3 inline-flex items-center gap-2 text-sm text-slate-600 dark:text-slate-300">
                        <input
                          type="checkbox"
                          checked={selectedIds.has(question.id)}
                          onChange={() => togglePracticeQuestion(question.id)}
                          disabled={selectedIds.size >= 20 && !selectedIds.has(question.id)}
                          className="h-4 w-4 accent-primary-600"
                        />
                        加入练习
                      </label>
                    )}
                  </div>
                  <div className="flex shrink-0 items-center gap-1">
                    <button onClick={() => handleEdit(question)} title="编辑题目" className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-primary-600 dark:hover:bg-slate-700"><Pencil className="h-4 w-4" /></button>
                    {question.status === 'ARCHIVED' ? (
                      <button onClick={() => void handleRestore(question)} title="恢复草稿" className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-primary-600 dark:hover:bg-slate-700"><RefreshCw className="h-4 w-4" /></button>
                    ) : (
                      <button onClick={() => void handleStatusChange(question)} title={question.status === 'PUBLISHED' ? '归档题目' : '发布题目'} className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-emerald-600 dark:hover:bg-slate-700">
                        {question.status === 'PUBLISHED' ? <Archive className="h-4 w-4" /> : <Check className="h-4 w-4" />}
                      </button>
                    )}
                    <button onClick={() => void handleDelete(question)} title="删除题目" className="rounded-lg p-2 text-slate-500 hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/30"><Trash2 className="h-4 w-4" /></button>
                  </div>
                </div>

                <div className="mt-4">
                  <button onClick={() => toggleReveal(question.id)} className="inline-flex items-center gap-2 text-sm font-medium text-primary-600 hover:text-primary-700">
                    {revealed ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                    {revealed ? '收起参考内容' : '查看参考答案'}
                  </button>
                  <AnimatePresence initial={false}>
                    {revealed && (
                      <motion.div initial={{ height: 0, opacity: 0 }} animate={{ height: 'auto', opacity: 1 }} exit={{ height: 0, opacity: 0 }} className="overflow-hidden">
                        <div className="mt-3 rounded-xl bg-slate-50 p-4 text-sm leading-6 text-slate-700 dark:bg-slate-900/60 dark:text-slate-300">
                          <p className="whitespace-pre-wrap">{question.referenceAnswer || '尚未填写参考答案。'}</p>
                          {question.keyPoints.length > 0 && <ul className="mt-3 list-disc space-y-1 pl-5">{question.keyPoints.map((point, index) => <li key={`${question.id}-${index}`}>{point}</li>)}</ul>}
                          {question.sourceContext && <details className="mt-4 border-t border-slate-200 pt-3 dark:border-slate-700"><summary className="cursor-pointer text-xs font-medium text-slate-500">生成依据</summary><p className="mt-2 whitespace-pre-wrap text-xs leading-5 text-slate-500">{question.sourceContext}</p></details>}
                        </div>
                      </motion.div>
                    )}
                  </AnimatePresence>
                </div>
              </article>
            );
          })}
        </div>
      </section>

      <AnimatePresence>
        {showGenerate && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/45 p-4" onMouseDown={event => { if (event.target === event.currentTarget) setShowGenerate(false); }}>
            <motion.div initial={{ opacity: 0, y: 8, scale: 0.98 }} animate={{ opacity: 1, y: 0, scale: 1 }} exit={{ opacity: 0, y: 8, scale: 0.98 }} className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl dark:bg-slate-800">
              <div className="mb-5 flex items-start justify-between gap-4">
                <div><h2 className="text-lg font-semibold text-slate-900 dark:text-white">生成面试题</h2><p className="mt-1 text-sm text-slate-500">题目仅使用当前知识库的检索片段生成。</p></div>
                <button onClick={() => setShowGenerate(false)} aria-label="关闭" className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-700"><X className="h-5 w-5" /></button>
              </div>
              <label className="mb-4 block text-sm font-medium text-slate-700 dark:text-slate-200">题目数量
                <input type="number" min={1} max={20} value={questionCount} onChange={event => setQuestionCount(Math.max(1, Math.min(20, Number(event.target.value) || 1)))} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal dark:border-slate-600 dark:bg-slate-700 dark:text-white" />
              </label>
              <label className="block text-sm font-medium text-slate-700 dark:text-slate-200">难度
                <select value={difficulty} onChange={event => setDifficulty(event.target.value as typeof difficulty)} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal dark:border-slate-600 dark:bg-slate-700 dark:text-white">
                  <option value="junior">初级</option><option value="mid">中级</option><option value="senior">高级</option>
                </select>
              </label>
              <div className="mt-6 flex justify-end gap-2">
                <button onClick={() => setShowGenerate(false)} className="rounded-lg px-4 py-2 text-sm text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-700">取消</button>
                <button onClick={() => void handleGenerate()} disabled={saving} className="inline-flex items-center gap-2 rounded-lg bg-primary-600 px-4 py-2 text-sm font-medium text-white hover:bg-primary-700 disabled:opacity-50">{saving && <LoaderCircle className="h-4 w-4 animate-spin" />}开始生成</button>
              </div>
            </motion.div>
          </div>
        )}
      </AnimatePresence>

      <AnimatePresence>
        {editingQuestion && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/45 p-4" onMouseDown={event => { if (event.target === event.currentTarget) setEditingQuestion(null); }}>
            <motion.div initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: 8 }} className="max-h-[90vh] w-full max-w-2xl overflow-y-auto rounded-2xl bg-white p-6 shadow-xl dark:bg-slate-800">
              <div className="mb-5 flex items-start justify-between"><div><h2 className="text-lg font-semibold text-slate-900 dark:text-white">编辑题目</h2><p className="mt-1 text-sm text-slate-500">确认问题和参考答案后再发布。</p></div><button onClick={() => setEditingQuestion(null)} aria-label="关闭" className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-700"><X className="h-5 w-5" /></button></div>
              <label className="mb-4 block text-sm font-medium text-slate-700 dark:text-slate-200">题目<textarea rows={4} value={editValues.question} onChange={event => setEditValues(previous => ({ ...previous, question: event.target.value }))} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal leading-6 dark:border-slate-600 dark:bg-slate-700 dark:text-white" /></label>
              <div className="mb-4 grid gap-4 sm:grid-cols-2">
                <label className="block text-sm font-medium text-slate-700 dark:text-slate-200">分类<input maxLength={100} value={editValues.category} onChange={event => setEditValues(previous => ({ ...previous, category: event.target.value }))} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal dark:border-slate-600 dark:bg-slate-700 dark:text-white" /></label>
                <label className="block text-sm font-medium text-slate-700 dark:text-slate-200">难度<select value={editValues.difficulty} onChange={event => setEditValues(previous => ({ ...previous, difficulty: event.target.value as KnowledgeBaseQuestion['difficulty'] }))} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal dark:border-slate-600 dark:bg-slate-700 dark:text-slate-100"><option value="junior">初级</option><option value="mid">中级</option><option value="senior">高级</option></select></label>
              </div>
              <label className="block text-sm font-medium text-slate-700 dark:text-slate-200">参考答案<textarea rows={7} maxLength={10000} value={editValues.referenceAnswer} onChange={event => setEditValues(previous => ({ ...previous, referenceAnswer: event.target.value }))} className="mt-2 block w-full rounded-lg border border-slate-200 bg-white px-3 py-2.5 font-normal leading-6 dark:border-slate-600 dark:bg-slate-700 dark:text-white" /></label>
              <div className="mt-6 flex justify-end gap-2"><button onClick={() => setEditingQuestion(null)} className="rounded-lg px-4 py-2 text-sm text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-700">取消</button><button onClick={() => void handleSave()} disabled={saving || !editValues.question.trim() || !editValues.category.trim()} className="rounded-lg bg-primary-600 px-4 py-2 text-sm font-medium text-white hover:bg-primary-700 disabled:opacity-50">保存修改</button></div>
            </motion.div>
          </div>
        )}
      </AnimatePresence>

      {showPractice && (
        <StartQuestionBankPracticeDialog
          knowledgeBaseId={knowledgeBaseId}
          questionIds={[...selectedIds]}
          onClose={() => setShowPractice(false)}
          onStart={onPracticeStarted}
        />
      )}
    </div>
  );
}
