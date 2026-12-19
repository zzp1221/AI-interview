import {useEffect, useRef, useState} from 'react';
import {AnimatePresence, motion} from 'framer-motion';
import {interviewApi} from '../api/interview';
import { skillApi, type CategoryDTO, type SkillDTO } from '../api/skill';
import ConfirmDialog from '../components/ConfirmDialog';
import InterviewConfigPanel from '../components/InterviewConfigPanel';
import InterviewChatPanel from '../components/InterviewChatPanel';
import type {CreateInterviewRequest, InterviewQuestion, InterviewSession} from '../types/interview';
import { createRequestId } from '../utils/requestId';

type InterviewStage = 'config' | 'interview';

interface Message {
  type: 'interviewer' | 'user';
  content: string;
  category?: string;
  questionIndex?: number;
}

interface InterviewProps {
  resumeText: string;
  resumeId?: number;
  existingSessionId?: string;
  onBack: () => void;
  onInterviewComplete: () => void;
}

type PendingInterview = Omit<CreateInterviewRequest, 'resumeText'>;

export default function Interview({ resumeText, resumeId, existingSessionId, onBack, onInterviewComplete }: InterviewProps) {
  const [stage, setStage] = useState<InterviewStage>('config');
  const [questionCount, setQuestionCount] = useState(8);
  const [session, setSession] = useState<InterviewSession | null>(null);
  const [currentQuestion, setCurrentQuestion] = useState<InterviewQuestion | null>(null);
  const [messages, setMessages] = useState<Message[]>([]);
  const [answer, setAnswer] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState('');
  const [isCreating, setIsCreating] = useState(false);
  const [checkingUnfinished, setCheckingUnfinished] = useState(false);
  const [unfinishedSession, setUnfinishedSession] = useState<InterviewSession | null>(null);
  const [showCompleteConfirm, setShowCompleteConfirm] = useState(false);
  const [forceCreateNew, setForceCreateNew] = useState(false);
  const [skills, setSkills] = useState<SkillDTO[]>([]);
  const [loadingSkills, setLoadingSkills] = useState(false);
  const [skillId, setSkillId] = useState('java-backend');
  const [difficulty, setDifficulty] = useState<'junior' | 'mid' | 'senior'>('mid');
  const [customJdText, setCustomJdText] = useState('');
  const [customCategories, setCustomCategories] = useState<CategoryDTO[]>([]);
  const [parsingJd, setParsingJd] = useState(false);
  const pendingKey = `text-interview-pending:${resumeId ?? ''}`;
  const submitted = useRef(false);
  const creating = useRef(false);
  const resumedCreation = useRef(false);

  // 检查是否有未完成的面试（组件挂载时和resumeId变化时）
  useEffect(() => {
    if (!resumeId || resumedCreation.current || existingSessionId) return;
    resumedCreation.current = true;
    let pending: PendingInterview | null = null;
    try {
      const saved = sessionStorage.getItem(pendingKey);
      pending = saved ? JSON.parse(saved) as PendingInterview : null;
    } catch {
      // A storage failure should leave the regular start flow available.
    }
    if (pending?.requestId && pending.resumeId === resumeId) {
      setQuestionCount(pending.questionCount);
      setForceCreateNew(Boolean(pending.forceCreate));
      setSkillId(pending.skillId ?? 'java-backend');
      setDifficulty(pending.difficulty ?? 'mid');
      setCustomJdText(pending.jdText ?? '');
      setCustomCategories(pending.customCategories ?? []);
      void startInterview(pending);
    } else {
      void checkUnfinishedSession();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resumeId, existingSessionId]);

  useEffect(() => {
    if (!existingSessionId) return;
    let active = true;
    setCheckingUnfinished(true);
    setError('');
    interviewApi.getSession(existingSessionId).then(existing => {
      if (active) restoreSession(existing);
    }).catch(error => {
      if (active) setError(error instanceof Error ? error.message : '练习会话加载失败');
    }).finally(() => {
      if (active) setCheckingUnfinished(false);
    });
    return () => { active = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [existingSessionId]);

  useEffect(() => {
    if (existingSessionId) return;
    const loadSkills = async () => {
      setLoadingSkills(true);
      try {
        const list = await skillApi.listSkills();
        setSkills(list);
      } catch (err) {
        console.error('加载面试方向失败', err);
      } finally {
        setLoadingSkills(false);
      }
    };
    loadSkills();
  }, [existingSessionId]);

  const checkUnfinishedSession = async () => {
    if (!resumeId) return;

    setCheckingUnfinished(true);
    try {
      const foundSession = await interviewApi.findUnfinishedSession(resumeId);
      if (foundSession) {
        setUnfinishedSession(foundSession);
      }
    } catch (err) {
      console.error('检查未完成面试失败', err);
    } finally {
      setCheckingUnfinished(false);
    }
  };

  const handleContinueUnfinished = () => {
    if (!unfinishedSession) return;
    setForceCreateNew(false);  // 重置强制创建标志
    restoreSession(unfinishedSession);
    setUnfinishedSession(null);
  };

    const handleStartNew = () => {
    setUnfinishedSession(null);
    setForceCreateNew(true);  // 标记需要强制创建新会话
  };

  const restoreSession = (sessionToRestore: InterviewSession) => {
    if (sessionToRestore.status === 'COMPLETED' || sessionToRestore.status === 'EVALUATED') {
      onInterviewComplete();
      return;
    }
    setSession(sessionToRestore);

    const currentQ = sessionToRestore.questions[sessionToRestore.currentQuestionIndex];
    if (currentQ) {
      setCurrentQuestion(currentQ);
      setAnswer(currentQ.userAnswer ?? '');

      const restoredMessages: Message[] = [];
      for (let i = 0; i <= sessionToRestore.currentQuestionIndex; i++) {
        const q = sessionToRestore.questions[i];
        restoredMessages.push({
          type: 'interviewer',
          content: q.question,
          category: q.category,
          questionIndex: i
        });
        if (q.userAnswer && i < sessionToRestore.currentQuestionIndex) {
          restoredMessages.push({
            type: 'user',
            content: q.userAnswer
          });
        }
      }
      setMessages(restoredMessages);
    }

    setStage('interview');
  };

  const handleParseJd = async () => {
    if (customJdText.trim().length < 50) {
      setError('JD 内容至少 50 字');
      return;
    }
    setParsingJd(true);
    setError('');
    try {
      const categories = await skillApi.parseJd(customJdText);
      setCustomCategories(categories);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'JD 解析失败');
    } finally {
      setParsingJd(false);
    }
  };

  const startInterview = async (pending?: PendingInterview) => {
    if (creating.current) return;
    creating.current = true;
    setIsCreating(true);
    setError('');

    try {
      const config: PendingInterview = pending ?? {
        questionCount,
        resumeId,
        forceCreate: forceCreateNew,
        skillId,
        difficulty,
        customCategories: skillId === 'custom'
          ? customCategories.map(cat => ({ key: cat.key, label: cat.label, priority: cat.priority, ref: cat.ref ?? null }))
          : undefined,
        jdText: skillId === 'custom' ? customJdText : undefined
      };
      const {requestId: pendingId, ...parameters} = config;
      let requestId = pendingId ?? createRequestId();
      try {
        const saved = sessionStorage.getItem(pendingKey);
        if (!pendingId && saved) {
          const {requestId: savedId, ...savedParameters} = JSON.parse(saved) as PendingInterview;
          if (savedId && JSON.stringify(savedParameters) === JSON.stringify(parameters)) {
            requestId = savedId;
          }
        }
        sessionStorage.setItem(pendingKey, JSON.stringify({...parameters, requestId}));
      } catch {
        // Creation still works with storage disabled.
      }
      const newSession = await interviewApi.createSession({...parameters, resumeText, requestId});
      try {
        sessionStorage.removeItem(pendingKey);
      } catch {
        // The request ID remains safe to reuse.
      }
      setForceCreateNew(false);
      restoreSession(newSession);
    } catch (err) {
      setError(err instanceof Error ? err.message : '创建面试失败，请重试');
    } finally {
      creating.current = false;
      setIsCreating(false);
    }
  };

  const handleSubmitAnswer = async () => {
    const submittedAnswer = answer.trim();
    if (!submittedAnswer || !session || !currentQuestion || submitted.current) return;

    submitted.current = true;
    setIsSubmitting(true);
    setError('');

    try {
      const response = await interviewApi.submitAnswer({
        sessionId: session.sessionId,
        questionIndex: currentQuestion.questionIndex,
        answer: submittedAnswer
      });

      setAnswer('');

      const nextQuestion = response.nextQuestion;
      if (response.hasNextQuestion && nextQuestion) {
        setCurrentQuestion(nextQuestion);
        setMessages(prev => [...prev, {type: 'user', content: submittedAnswer}, {
          type: 'interviewer',
          content: nextQuestion.question,
          category: nextQuestion.category,
          questionIndex: nextQuestion.questionIndex
        }]);
      } else {
        // 面试已完成，评估将在后台进行，跳转到面试记录页
        onInterviewComplete();
      }
    } catch (err) {
      try {
        const latest = await interviewApi.getSession(session.sessionId);
        if (latest.currentQuestionIndex !== currentQuestion.questionIndex
            || latest.status === 'COMPLETED' || latest.status === 'EVALUATED') {
          restoreSession(latest);
          return;
        }
      } catch {
        // Keep the draft available if progress cannot be fetched.
      }
      setError(err instanceof Error ? err.message : '提交答案失败，请重试');
    } finally {
      submitted.current = false;
      setIsSubmitting(false);
    }
  };

  const handleCompleteEarly = async () => {
    if (!session || submitted.current) return;

    submitted.current = true;
    setIsSubmitting(true);
    setError('');
    try {
      await interviewApi.completeInterview(session.sessionId);
      setShowCompleteConfirm(false);
      // 面试已完成，评估将在后台进行，跳转到面试记录页
      onInterviewComplete();
    } catch (err) {
      setError(err instanceof Error ? err.message : '提前交卷失败，请重试');
    } finally {
      submitted.current = false;
      setIsSubmitting(false);
    }
  };

    // 配置界面
  const renderConfig = () => {
    return (
      <InterviewConfigPanel
        questionCount={questionCount}
        onQuestionCountChange={setQuestionCount}
        onStart={() => void startInterview()}
        isCreating={isCreating}
        checkingUnfinished={checkingUnfinished}
        unfinishedSession={unfinishedSession}
        onContinueUnfinished={handleContinueUnfinished}
        onStartNew={handleStartNew}
        resumeText={resumeText}
        onBack={onBack}
        error={error}
        skills={skills}
        loadingSkills={loadingSkills}
        skillId={skillId}
        onSkillChange={setSkillId}
        difficulty={difficulty}
        onDifficultyChange={setDifficulty}
        customJdText={customJdText}
        onCustomJdTextChange={setCustomJdText}
        customCategories={customCategories}
        parsingJd={parsingJd}
        onParseJd={handleParseJd}
      />
    );
  };

    // 面试对话界面
  const renderInterview = () => {
    if (!session || !currentQuestion) return null;

    return (
      <InterviewChatPanel
        session={session}
        currentQuestion={currentQuestion}
        messages={messages}
        answer={answer}
        onAnswerChange={setAnswer}
        onSubmit={handleSubmitAnswer}
        onCompleteEarly={handleCompleteEarly}
        isSubmitting={isSubmitting}
        error={error}
        showCompleteConfirm={showCompleteConfirm}
        onShowCompleteConfirm={setShowCompleteConfirm}
      />
    );
  };

  if (existingSessionId && stage === 'config') {
    return (
      <div className="mx-auto max-w-2xl px-4 py-12 text-center">
        {error ? <p role="alert" className="mb-4 text-sm text-red-600 dark:text-red-300">{error}</p> : (
          <p className="mb-4 text-sm text-slate-500 dark:text-slate-300">正在加载练习会话…</p>
        )}
        {error && <button onClick={onBack} className="text-sm font-medium text-primary-600 hover:text-primary-700">返回题库</button>}
      </div>
    );
  }

  const stageSubtitles = {
    config: '配置您的面试参数',
    interview: '认真回答每个问题，展示您的实力'
  };

    return (
    <div className="pb-10">
      {/* 页面头部 */}
        <motion.div
        className="text-center mb-10"
        initial={{ opacity: 0, y: -20 }}
        animate={{ opacity: 1, y: 0 }}
      >
            <h1 className="text-3xl font-bold text-slate-900 dark:text-white mb-2 flex items-center justify-center gap-3">
          <div className="w-12 h-12 bg-gradient-to-br from-primary-500 to-primary-600 rounded-xl flex items-center justify-center">
            <svg className="w-6 h-6 text-white" viewBox="0 0 24 24" fill="none">
              <path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/>
              <path d="M19 10v2a7 7 0 0 1-14 0v-2" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/>
              <line x1="12" y1="19" x2="12" y2="23" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/>
              <line x1="8" y1="23" x2="16" y2="23" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/>
            </svg>
          </div>
          模拟面试
        </h1>
            <p className="text-slate-500 dark:text-slate-400">{stageSubtitles[stage]}</p>
      </motion.div>

        <AnimatePresence mode="wait" initial={false}>
        {stage === 'config' && (
          <motion.div
            key="config"
            initial={{ opacity: 0, y: 20 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -20 }}
            transition={{ duration: 0.3 }}
          >
            {renderConfig()}
          </motion.div>
        )}
        {stage === 'interview' && (
          <motion.div
            key="interview"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.3 }}
          >
            {renderInterview()}
          </motion.div>
        )}
      </AnimatePresence>

        {/* 提前交卷确认对话框 */}
      <ConfirmDialog
        open={showCompleteConfirm}
        title="提前交卷"
        message="确定要提前交卷吗？未回答的问题将按0分计算。"
        confirmText="确定交卷"
        cancelText="取消"
        confirmVariant="warning"
        loading={isSubmitting}
        onConfirm={handleCompleteEarly}
        onCancel={() => setShowCompleteConfirm(false)}
      />
    </div>
  );
}
