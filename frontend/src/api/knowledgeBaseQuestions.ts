import { request } from './request';
import type { InterviewSession } from '../types/interview';

export type KnowledgeBaseQuestionStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
export type QuestionGenerationStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED';

export interface KnowledgeBaseQuestion {
  id: number;
  knowledgeBaseId: number;
  knowledgeBaseName: string;
  category: string;
  difficulty: 'junior' | 'mid' | 'senior';
  question: string;
  referenceAnswer: string | null;
  keyPoints: string[];
  sourceContext: string | null;
  status: KnowledgeBaseQuestionStatus;
  createdAt: string;
  updatedAt: string;
}

export interface QuestionGenerationJob {
  id: number;
  knowledgeBaseId: number;
  status: QuestionGenerationStatus;
  requestedCount: number;
  generatedCount: number;
  errorMessage: string | null;
  updatedAt: string;
}

export const knowledgeBaseQuestionsApi = {
  list(knowledgeBaseId: number, status?: KnowledgeBaseQuestionStatus, keyword?: string) {
    const params = new URLSearchParams();
    if (status) params.set('status', status);
    if (keyword?.trim()) params.set('keyword', keyword.trim());
    const query = params.toString();
    return request.get<KnowledgeBaseQuestion[]>(
      `/api/knowledgebase/${knowledgeBaseId}/questions${query ? `?${query}` : ''}`,
    );
  },

  generate(knowledgeBaseId: number, questionCount: number, difficulty: string) {
    return request.post<QuestionGenerationJob>(
      `/api/knowledgebase/${knowledgeBaseId}/questions/generate`,
      { questionCount, difficulty },
    );
  },

  getJob(jobId: number) {
    return request.get<QuestionGenerationJob>(`/api/knowledgebase/question-generation/${jobId}`);
  },

  getLatestJob(knowledgeBaseId: number) {
    return request.get<QuestionGenerationJob | null>(`/api/knowledgebase/${knowledgeBaseId}/questions/generation-status`);
  },

  update(questionId: number, values: Pick<KnowledgeBaseQuestion, 'question' | 'category' | 'difficulty' | 'referenceAnswer'>) {
    return request.put<KnowledgeBaseQuestion>(`/api/knowledgebase/questions/${questionId}`, values);
  },

  updateStatus(questionId: number, status: KnowledgeBaseQuestionStatus) {
    return request.put<KnowledgeBaseQuestion>(
      `/api/knowledgebase/questions/${questionId}/status`,
      { status },
    );
  },

  delete(questionId: number) {
    return request.delete<void>(`/api/knowledgebase/questions/${questionId}`);
  },

  startPractice(knowledgeBaseId: number, resumeId: number, questionIds: number[], requestId: string) {
    return request.post<InterviewSession>(`/api/knowledgebase/${knowledgeBaseId}/questions/practice`, {
      resumeId, questionIds, requestId,
    });
  },
};
