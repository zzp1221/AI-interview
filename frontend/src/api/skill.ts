import { request } from './request';

export interface CategoryDTO {
  key: string;
  label: string;
  priority: 'CORE' | 'NORMAL';
  ref?: string | null;
  shared?: boolean;
}

export interface SkillDTO {
  id: string;
  name: string;
  description: string;
  categories: CategoryDTO[];
  isPreset: boolean;
  sourceJd: string | null;
}

export const skillApi = {
  async listSkills(): Promise<SkillDTO[]> {
    return request.get<SkillDTO[]>('/api/interview/skills');
  },

  async getSkill(id: string): Promise<SkillDTO> {
    return request.get<SkillDTO>(`/api/interview/skills/${id}`);
  },

  async parseJd(jdText: string): Promise<CategoryDTO[]> {
    return request.post<CategoryDTO[]>('/api/interview/skills/parse-jd', { jdText });
  },
};

