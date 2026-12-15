import { Fragment, useCallback, useEffect, useMemo, useState } from 'react';
import type { DragEvent } from 'react';
import { interviewScheduleApi } from '../api/interviewSchedule';
import type {
  CreateInterviewScheduleRequest,
  InterviewSchedule,
  InterviewStatus,
} from '../types/interviewSchedule';
import { formatDateTime } from '../utils/date';
import { CalendarDays, CheckCircle2, ChevronLeft, ChevronRight, List, Loader2, Plus, Save, Trash2, Wand2 } from 'lucide-react';

const EMPTY_FORM: CreateInterviewScheduleRequest = {
  companyName: '',
  position: '',
  interviewTime: '',
  interviewType: 'VIDEO',
  meetingLink: '',
  roundNumber: 1,
  interviewer: '',
  notes: '',
};

const STATUS_OPTIONS: Array<{ value: InterviewStatus; label: string }> = [
  { value: 'PENDING', label: '待进行' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'CANCELLED', label: '已取消' },
  { value: 'RESCHEDULED', label: '已改期' },
];

function toInputDateTime(value?: string | Date): string {
  if (!value) return '';
  const date = typeof value === 'string' ? new Date(value) : value;
  if (Number.isNaN(date.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  const yyyy = date.getFullYear();
  const mm = pad(date.getMonth() + 1);
  const dd = pad(date.getDate());
  const hh = pad(date.getHours());
  const min = pad(date.getMinutes());
  return `${yyyy}-${mm}-${dd}T${hh}:${min}`;
}

function toApiDateTime(input: string): string {
  if (!input) return input;
  return input.length === 16 ? `${input}:00` : input;
}

function dateKey(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function startOfWeek(date: Date): Date {
  const copy = new Date(date.getFullYear(), date.getMonth(), date.getDate());
  const day = copy.getDay();
  const diff = day === 0 ? -6 : 1 - day;
  copy.setDate(copy.getDate() + diff);
  return copy;
}

function addDays(date: Date, days: number): Date {
  const copy = new Date(date.getFullYear(), date.getMonth(), date.getDate());
  copy.setDate(copy.getDate() + days);
  return copy;
}

function monthGrid(anchor: Date): Date[] {
  const first = new Date(anchor.getFullYear(), anchor.getMonth(), 1);
  const weekStart = startOfWeek(first);
  return Array.from({ length: 42 }, (_, idx) => addDays(weekStart, idx));
}

function hoursForTimeline(start = 8, end = 21): number[] {
  const result: number[] = [];
  for (let h = start; h <= end; h++) {
    result.push(h);
  }
  return result;
}

function hourLabel(hour: number): string {
  return `${String(hour).padStart(2, '0')}:00`;
}

function conflictCountForDay(dayItems: InterviewSchedule[]): number {
  if (dayItems.length < 2) return 0;
  let conflicts = 0;
  for (let i = 0; i < dayItems.length; i++) {
    const t1 = new Date(dayItems[i].interviewTime).getTime();
    for (let j = i + 1; j < dayItems.length; j++) {
      const t2 = new Date(dayItems[j].interviewTime).getTime();
      if (Math.abs(t1 - t2) <= 60 * 60 * 1000) {
        conflicts++;
      }
    }
  }
  return conflicts;
}

export default function InterviewSchedulePage() {
  const [items, setItems] = useState<InterviewSchedule[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | InterviewStatus>('ALL');
  const [editingId, setEditingId] = useState<number | null>(null);
  const [form, setForm] = useState<CreateInterviewScheduleRequest>(EMPTY_FORM);
  const [rawText, setRawText] = useState('');
  const [parsing, setParsing] = useState(false);
  const [parseNotice, setParseNotice] = useState('');
  const [viewMode, setViewMode] = useState<'list' | 'month' | 'week'>('list');
  const [anchorDate, setAnchorDate] = useState(() => new Date());
  const [dragOverDateKey, setDragOverDateKey] = useState<string | null>(null);
  const [success, setSuccess] = useState('');

  const loadSchedules = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const data = await interviewScheduleApi.list(
        statusFilter === 'ALL' ? undefined : { status: statusFilter }
      );
      setItems(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载面试日程失败');
    } finally {
      setLoading(false);
    }
  }, [statusFilter]);

  useEffect(() => {
    loadSchedules();
  }, [loadSchedules]);

  const handleEdit = (item: InterviewSchedule) => {
    setEditingId(item.id);
    setForm({
      companyName: item.companyName,
      position: item.position,
      interviewTime: toInputDateTime(item.interviewTime),
      interviewType: item.interviewType ?? 'VIDEO',
      meetingLink: item.meetingLink ?? '',
      roundNumber: item.roundNumber ?? 1,
      interviewer: item.interviewer ?? '',
      notes: item.notes ?? '',
    });
  };

  const resetForm = () => {
    setEditingId(null);
    setForm(EMPTY_FORM);
  };

  const handleSubmit = async () => {
    if (!form.companyName.trim() || !form.position.trim() || !form.interviewTime) {
      setError('请填写公司、岗位和面试时间');
      return;
    }
    setSaving(true);
    setError('');
    try {
      const payload: CreateInterviewScheduleRequest = {
        ...form,
        interviewTime: toApiDateTime(form.interviewTime),
      };
      if (editingId) {
        await interviewScheduleApi.update(editingId, payload);
      } else {
        await interviewScheduleApi.create(payload);
      }
      setSuccess(editingId ? '日程已更新' : '日程已创建');
      resetForm();
      await loadSchedules();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async (id: number) => {
    if (!window.confirm('确认删除该面试日程吗？')) return;
    try {
      await interviewScheduleApi.remove(id);
      if (editingId === id) resetForm();
      setSuccess('日程已删除');
      await loadSchedules();
    } catch (err) {
      setError(err instanceof Error ? err.message : '删除失败');
    }
  };

  const handleStatusChange = async (id: number, status: InterviewStatus) => {
    try {
      await interviewScheduleApi.updateStatus(id, status);
      setSuccess('日程状态已更新');
      await loadSchedules();
    } catch (err) {
      setError(err instanceof Error ? err.message : '更新状态失败');
    }
  };

  const handleParse = async () => {
    if (!rawText.trim()) {
      setError('请先粘贴邀约文本');
      return;
    }
    setParsing(true);
    setError('');
    setParseNotice('');
    try {
      const parsed = await interviewScheduleApi.parse(rawText, 'other');
      if (!parsed.success || !parsed.data) {
        setError(parsed.log || '解析失败，请手动填写');
        return;
      }
      setForm({
        ...EMPTY_FORM,
        ...parsed.data,
        interviewTime: toInputDateTime(parsed.data.interviewTime),
      });
      setParseNotice(parsed.log);
    } catch (err) {
      setError(err instanceof Error ? err.message : '解析失败');
    } finally {
      setParsing(false);
    }
  };

  const title = useMemo(() => (editingId ? '编辑面试日程' : '新建面试日程'), [editingId]);
  const groupedByDate = useMemo(() => {
    const map = new Map<string, InterviewSchedule[]>();
    for (const item of items) {
      const key = dateKey(new Date(item.interviewTime));
      const arr = map.get(key) ?? [];
      arr.push(item);
      map.set(key, arr);
    }
    map.forEach((arr) => arr.sort((a, b) => new Date(a.interviewTime).getTime() - new Date(b.interviewTime).getTime()));
    return map;
  }, [items]);
  const itemById = useMemo(() => new Map(items.map((item) => [item.id, item])), [items]);

  const monthDays = useMemo(() => monthGrid(anchorDate), [anchorDate]);
  const timelineHours = useMemo(() => hoursForTimeline(), []);
  const weekDays = useMemo(() => {
    const start = startOfWeek(anchorDate);
    return Array.from({ length: 7 }, (_, idx) => addDays(start, idx));
  }, [anchorDate]);

  const goPrev = () => {
    setAnchorDate((prev) =>
      viewMode === 'week'
        ? addDays(prev, -7)
        : new Date(prev.getFullYear(), prev.getMonth() - 1, 1)
    );
  };

  const goNext = () => {
    setAnchorDate((prev) =>
      viewMode === 'week'
        ? addDays(prev, 7)
        : new Date(prev.getFullYear(), prev.getMonth() + 1, 1)
    );
  };

  const calendarTitle = useMemo(() => {
    if (viewMode === 'week') {
      const start = weekDays[0];
      const end = weekDays[6];
      return `${start.getFullYear()}-${String(start.getMonth() + 1).padStart(2, '0')}-${String(start.getDate()).padStart(2, '0')} 至 ${end.getFullYear()}-${String(end.getMonth() + 1).padStart(2, '0')}-${String(end.getDate()).padStart(2, '0')}`;
    }
    return `${anchorDate.getFullYear()}年${anchorDate.getMonth() + 1}月`;
  }, [anchorDate, viewMode, weekDays]);

  const moveScheduleToDate = async (itemId: number, targetDate: Date, targetHour?: number) => {
    const item = itemById.get(itemId);
    if (!item || saving) return;
    const old = new Date(item.interviewTime);
    if (Number.isNaN(old.getTime())) return;
    const nextHour = targetHour == null ? old.getHours() : targetHour;
    const next = new Date(targetDate.getFullYear(), targetDate.getMonth(), targetDate.getDate(), nextHour, old.getMinutes(), old.getSeconds());
    if (old.getTime() === next.getTime()) return;
    setSaving(true);
    setError('');
    try {
      const interviewTime = toInputDateTime(next) + ':' + String(next.getSeconds()).padStart(2, '0');
      await interviewScheduleApi.reschedule(item.id, interviewTime);
      if (editingId === item.id) setForm((current) => ({ ...current, interviewTime: toInputDateTime(next) }));
      setSuccess(`已改期到 ${next.getMonth() + 1}/${next.getDate()} ${String(next.getHours()).padStart(2, '0')}:${String(next.getMinutes()).padStart(2, '0')}`);
      await loadSchedules();
    } catch (err) {
      setError(err instanceof Error ? err.message : '拖拽改期失败');
    } finally {
      setSaving(false);
    }
  };

  const onDropToDateCell = async (event: DragEvent<HTMLDivElement>, day: Date, targetHour?: number) => {
    event.preventDefault();
    const idText = event.dataTransfer.getData('text/plain');
    setDragOverDateKey(null);
    if (!idText) return;
    const id = Number(idText);
    if (!Number.isFinite(id)) return;
    await moveScheduleToDate(id, day, targetHour);
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-slate-800 dark:text-white flex items-center gap-2">
            <CalendarDays className="w-6 h-6 text-primary-500" />
            面试日程
          </h1>
          <p className="text-slate-500 dark:text-slate-400 mt-1">统一管理待进行和历史面试安排</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            onClick={() => setViewMode('list')}
            className={`px-3 py-2 rounded-lg text-sm border ${
              viewMode === 'list'
                ? 'bg-primary-500 text-white border-primary-500'
                : 'border-slate-200 dark:border-slate-600 text-slate-600 dark:text-slate-300'
            }`}
          >
            <span className="inline-flex items-center gap-1"><List className="w-4 h-4" />列表</span>
          </button>
          <button
            onClick={() => setViewMode('month')}
            className={`px-3 py-2 rounded-lg text-sm border ${
              viewMode === 'month'
                ? 'bg-primary-500 text-white border-primary-500'
                : 'border-slate-200 dark:border-slate-600 text-slate-600 dark:text-slate-300'
            }`}
          >
            月视图
          </button>
          <button
            onClick={() => setViewMode('week')}
            className={`px-3 py-2 rounded-lg text-sm border ${
              viewMode === 'week'
                ? 'bg-primary-500 text-white border-primary-500'
                : 'border-slate-200 dark:border-slate-600 text-slate-600 dark:text-slate-300'
            }`}
          >
            周视图
          </button>
        </div>
      </div>

      {error && (
        <div className="rounded-xl border border-red-200 bg-red-50 text-red-700 px-4 py-3 text-sm dark:bg-red-900/20 dark:border-red-800 dark:text-red-300">
          {error}
        </div>
      )}
      {success && (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 text-emerald-700 px-4 py-3 text-sm dark:bg-emerald-900/20 dark:border-emerald-800 dark:text-emerald-300 flex items-center justify-between">
          <span className="inline-flex items-center gap-1">
            <CheckCircle2 className="w-4 h-4" />
            {success}
          </span>
          <button onClick={() => setSuccess('')} className="text-emerald-600/80 hover:text-emerald-700">关闭</button>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-2 bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700">
          <div className="p-4 border-b border-slate-100 dark:border-slate-700 flex items-center justify-between">
            <h2 className="font-semibold text-slate-800 dark:text-white">
              {viewMode === 'list' ? '日程列表' : '日程日历'}
            </h2>
            <select
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value as 'ALL' | InterviewStatus)}
              className="px-3 py-2 text-sm rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
            >
              <option value="ALL">全部状态</option>
              {STATUS_OPTIONS.map((s) => (
                <option key={s.value} value={s.value}>
                  {s.label}
                </option>
              ))}
            </select>
          </div>

          {loading ? (
            <div className="py-12 flex items-center justify-center text-slate-500 dark:text-slate-400">
              <Loader2 className="w-5 h-5 animate-spin mr-2" />
              加载中...
            </div>
          ) : items.length === 0 ? (
            <div className="py-12 text-center text-slate-500 dark:text-slate-400">暂无日程</div>
          ) : viewMode === 'month' ? (
            <div className="p-4">
              <div className="flex items-center justify-between mb-3">
                <button onClick={goPrev} className="p-2 rounded-md border border-slate-200 dark:border-slate-600">
                  <ChevronLeft className="w-4 h-4" />
                </button>
                <div className="font-medium text-slate-700 dark:text-slate-200">{calendarTitle}</div>
                <button onClick={goNext} className="p-2 rounded-md border border-slate-200 dark:border-slate-600">
                  <ChevronRight className="w-4 h-4" />
                </button>
              </div>
              <div className="grid grid-cols-7 gap-2 text-xs text-slate-500 dark:text-slate-400 mb-2">
                {['一', '二', '三', '四', '五', '六', '日'].map((d) => (
                  <div key={d} className="text-center">{d}</div>
                ))}
              </div>
              <div className="grid grid-cols-7 gap-2">
                {monthDays.map((day) => {
                  const key = dateKey(day);
                  const dayItems = groupedByDate.get(key) ?? [];
                  const currentMonth = day.getMonth() === anchorDate.getMonth();
                  const conflicts = conflictCountForDay(dayItems);
                  return (
                    <div
                      key={key}
                      onDragOver={(e) => {
                        e.preventDefault();
                        setDragOverDateKey(key);
                      }}
                      onDragLeave={() => setDragOverDateKey((v) => (v === key ? null : v))}
                      onDrop={(e) => {
                        void onDropToDateCell(e, day);
                      }}
                      className={`min-h-24 rounded-lg border p-2 ${
                        currentMonth
                          ? 'border-slate-200 dark:border-slate-700'
                          : 'border-slate-100 dark:border-slate-800 opacity-60'
                      } ${dragOverDateKey === key ? 'ring-2 ring-primary-400' : ''}`}
                    >
                      <div className="text-xs mb-1 text-slate-500 dark:text-slate-400">{day.getDate()}</div>
                      {conflicts > 0 && (
                        <div className="mb-1 text-[10px] px-1.5 py-0.5 inline-block rounded bg-amber-100 text-amber-700 dark:bg-amber-900/20 dark:text-amber-300">
                          {conflicts} 处时间冲突
                        </div>
                      )}
                      <div className="space-y-1">
                        {dayItems.slice(0, 3).map((it) => (
                          <button
                            key={it.id}
                            draggable
                            onDragStart={(e) => e.dataTransfer.setData('text/plain', String(it.id))}
                            onClick={() => handleEdit(it)}
                            className="w-full text-left px-1.5 py-1 rounded bg-primary-50 dark:bg-primary-900/20 text-primary-700 dark:text-primary-300 text-[11px] truncate"
                            title={`${it.companyName} - ${it.position}`}
                          >
                            {it.companyName} / {it.position}
                          </button>
                        ))}
                        {dayItems.length > 3 && (
                          <div className="text-[11px] text-slate-400">+{dayItems.length - 3} 条</div>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          ) : viewMode === 'week' ? (
            <div className="p-4">
              <div className="flex items-center justify-between mb-3">
                <button onClick={goPrev} className="p-2 rounded-md border border-slate-200 dark:border-slate-600">
                  <ChevronLeft className="w-4 h-4" />
                </button>
                <div className="font-medium text-slate-700 dark:text-slate-200">{calendarTitle}</div>
                <button onClick={goNext} className="p-2 rounded-md border border-slate-200 dark:border-slate-600">
                  <ChevronRight className="w-4 h-4" />
                </button>
              </div>
              <div className="grid grid-cols-1 md:grid-cols-7 gap-2">
                {weekDays.map((day) => {
                  const key = dateKey(day);
                  const dayItems = groupedByDate.get(key) ?? [];
                  const conflicts = conflictCountForDay(dayItems);
                  return (
                    <div
                      key={key}
                      onDragOver={(e) => {
                        e.preventDefault();
                        setDragOverDateKey(key);
                      }}
                      onDragLeave={() => setDragOverDateKey((v) => (v === key ? null : v))}
                      onDrop={(e) => {
                        void onDropToDateCell(e, day);
                      }}
                      className={`rounded-lg border border-slate-200 dark:border-slate-700 p-2 min-h-32 ${
                        dragOverDateKey === key ? 'ring-2 ring-primary-400' : ''
                      }`}
                    >
                      <div className="text-xs text-slate-500 dark:text-slate-400 mb-2">
                        {day.getMonth() + 1}/{day.getDate()}
                      </div>
                      {conflicts > 0 && (
                        <div className="mb-2 text-[10px] px-1.5 py-0.5 inline-block rounded bg-amber-100 text-amber-700 dark:bg-amber-900/20 dark:text-amber-300">
                          {conflicts} 处冲突
                        </div>
                      )}
                      <div className="space-y-1">
                        {dayItems.length === 0 && (
                          <div className="text-[11px] text-slate-400">无安排</div>
                        )}
                        {dayItems.map((it) => (
                          <button
                            key={it.id}
                            draggable
                            onDragStart={(e) => e.dataTransfer.setData('text/plain', String(it.id))}
                            onClick={() => handleEdit(it)}
                            className="w-full text-left px-1.5 py-1 rounded bg-primary-50 dark:bg-primary-900/20 text-primary-700 dark:text-primary-300 text-[11px]"
                          >
                            <div className="truncate">{it.companyName}</div>
                            <div className="truncate opacity-80">{new Date(it.interviewTime).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}</div>
                          </button>
                        ))}
                      </div>
                    </div>
                  );
                })}
              </div>
              <div className="mt-4 border-t border-slate-200 dark:border-slate-700 pt-3">
                <div className="text-xs text-slate-500 dark:text-slate-400 mb-2">周视图时间轴（可拖拽到指定小时）</div>
                <div className="grid gap-2" style={{ gridTemplateColumns: `64px repeat(${weekDays.length}, minmax(0, 1fr))` }}>
                  <div />
                  {weekDays.map((day) => (
                    <div key={`head-${dateKey(day)}`} className="text-[11px] text-center text-slate-500 dark:text-slate-400">
                      {day.getMonth() + 1}/{day.getDate()}
                    </div>
                  ))}
                  {timelineHours.map((hour) => (
                    <Fragment key={`row-${hour}`}>
                      <div key={`label-${hour}`} className="text-[11px] text-slate-400 pt-1">
                        {hourLabel(hour)}
                      </div>
                      {weekDays.map((day) => {
                        const key = `${dateKey(day)}-${hour}`;
                        const hits = (groupedByDate.get(dateKey(day)) ?? []).filter((it) => new Date(it.interviewTime).getHours() === hour);
                        return (
                          <div
                            key={key}
                            onDragOver={(e) => {
                              e.preventDefault();
                              setDragOverDateKey(key);
                            }}
                            onDragLeave={() => setDragOverDateKey((v) => (v === key ? null : v))}
                            onDrop={(e) => {
                              void onDropToDateCell(e, day, hour);
                            }}
                            className={`min-h-8 border border-slate-100 dark:border-slate-700 rounded p-0.5 ${
                              dragOverDateKey === key ? 'ring-2 ring-primary-400' : ''
                            }`}
                          >
                            {hits.map((it) => (
                              <button
                                key={it.id}
                                draggable
                                onDragStart={(e) => e.dataTransfer.setData('text/plain', String(it.id))}
                                onClick={() => handleEdit(it)}
                                className="w-full text-left px-1 py-0.5 rounded bg-indigo-50 dark:bg-indigo-900/20 text-indigo-700 dark:text-indigo-300 text-[10px] truncate"
                              >
                                {it.companyName}
                              </button>
                            ))}
                          </div>
                        );
                      })}
                    </Fragment>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-sm">
                <thead className="text-slate-500 dark:text-slate-400 border-b border-slate-100 dark:border-slate-700">
                  <tr>
                    <th className="text-left p-3">公司/岗位</th>
                    <th className="text-left p-3">时间</th>
                    <th className="text-left p-3">状态</th>
                    <th className="text-right p-3">操作</th>
                  </tr>
                </thead>
                <tbody>
                  {items.map((item) => (
                    <tr key={item.id} className="border-b border-slate-50 dark:border-slate-700">
                      <td className="p-3">
                        <div className="font-medium text-slate-800 dark:text-white">{item.companyName}</div>
                        <div className="text-slate-500 dark:text-slate-400">{item.position}</div>
                      </td>
                      <td className="p-3 text-slate-600 dark:text-slate-300">{formatDateTime(item.interviewTime)}</td>
                      <td className="p-3">
                        <select
                          value={item.status}
                          onChange={(e) => handleStatusChange(item.id, e.target.value as InterviewStatus)}
                          className="px-2 py-1 rounded-md border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
                        >
                          {STATUS_OPTIONS.map((s) => (
                            <option key={s.value} value={s.value}>
                              {s.label}
                            </option>
                          ))}
                        </select>
                      </td>
                      <td className="p-3 text-right space-x-2">
                        <button
                          onClick={() => handleEdit(item)}
                          className="px-3 py-1.5 rounded-md border border-slate-200 dark:border-slate-600 text-slate-700 dark:text-slate-200"
                        >
                          编辑
                        </button>
                        <button
                          onClick={() => handleDelete(item.id)}
                          className="px-3 py-1.5 rounded-md border border-red-200 text-red-600 dark:border-red-700 dark:text-red-300"
                        >
                          删除
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="space-y-4">
          <div className="bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 p-4">
            <h2 className="font-semibold text-slate-800 dark:text-white mb-3">从邀约文本解析</h2>
            <textarea
              value={rawText}
              onChange={(e) => {
                setRawText(e.target.value);
                setParseNotice('');
              }}
              rows={5}
              maxLength={12000}
              placeholder="粘贴邮件/IM 邀约文本"
              className="w-full p-3 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
            />
            <button
              onClick={handleParse}
              disabled={parsing}
              className="mt-3 w-full inline-flex items-center justify-center gap-2 px-3 py-2 rounded-lg bg-indigo-500 text-white disabled:opacity-60"
            >
              {parsing ? <Loader2 className="w-4 h-4 animate-spin" /> : <Wand2 className="w-4 h-4" />}
              解析填充表单
            </button>
            {parseNotice && <p role="status" className="mt-2 text-sm text-slate-500 dark:text-slate-400">{parseNotice}</p>}
          </div>

          <div className="bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 p-4">
            <h2 className="font-semibold text-slate-800 dark:text-white mb-3">{title}</h2>
            <div className="space-y-3">
              <input
                value={form.companyName}
                onChange={(e) => setForm({ ...form, companyName: e.target.value })}
                placeholder="公司名称"
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              />
              <input
                value={form.position}
                onChange={(e) => setForm({ ...form, position: e.target.value })}
                placeholder="岗位"
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              />
              <input
                type="datetime-local"
                value={form.interviewTime}
                onChange={(e) => setForm({ ...form, interviewTime: e.target.value })}
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              />
              <select
                value={form.interviewType ?? 'VIDEO'}
                onChange={(e) => setForm({ ...form, interviewType: e.target.value })}
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              >
                <option value="VIDEO">视频</option>
                <option value="ONSITE">现场</option>
                <option value="PHONE">电话</option>
              </select>
              <input
                value={form.meetingLink ?? ''}
                onChange={(e) => setForm({ ...form, meetingLink: e.target.value })}
                placeholder="会议链接（可选）"
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              />
              <div className="grid grid-cols-2 gap-3">
                <label className="space-y-1 text-sm text-slate-600 dark:text-slate-300">
                  <span>面试轮次</span>
                  <input
                    type="number"
                    min={1}
                    value={form.roundNumber ?? ''}
                    onChange={(e) => setForm({ ...form, roundNumber: e.target.valueAsNumber || undefined })}
                    className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900"
                  />
                </label>
                <label className="space-y-1 text-sm text-slate-600 dark:text-slate-300">
                  <span>面试官</span>
                  <input
                    value={form.interviewer ?? ''}
                    onChange={(e) => setForm({ ...form, interviewer: e.target.value })}
                    className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900"
                  />
                </label>
              </div>
              <textarea
                value={form.notes ?? ''}
                onChange={(e) => setForm({ ...form, notes: e.target.value })}
                rows={3}
                placeholder="备注（可选）"
                className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200"
              />
            </div>
            <div className="mt-4 flex gap-2">
              <button
                onClick={handleSubmit}
                disabled={saving}
                className="flex-1 inline-flex items-center justify-center gap-2 px-3 py-2 rounded-lg bg-primary-500 text-white disabled:opacity-60"
              >
                {saving ? <Loader2 className="w-4 h-4 animate-spin" /> : editingId ? <Save className="w-4 h-4" /> : <Plus className="w-4 h-4" />}
                {editingId ? '保存修改' : '新增日程'}
              </button>
              {editingId && (
                <>
                  <button
                    onClick={resetForm}
                    disabled={saving}
                    className="px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-600 text-slate-700 dark:text-slate-200"
                  >
                    取消
                  </button>
                  <button
                    onClick={() => handleDelete(editingId)}
                    disabled={saving}
                    aria-label="删除当前日程"
                    title="删除当前日程"
                    className="px-3 py-2 rounded-lg border border-red-200 text-red-600 dark:border-red-700 dark:text-red-300"
                  >
                    <Trash2 className="w-4 h-4" />
                  </button>
                </>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
