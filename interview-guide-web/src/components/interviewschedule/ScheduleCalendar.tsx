import React, {useMemo} from 'react';
import dayjs from 'dayjs';
import {Calendar, dayjsLocalizer, type SlotInfo, type View} from 'react-big-calendar';
import withDragAndDropImport, {type EventInteractionArgs} from 'react-big-calendar/lib/addons/dragAndDrop';
import 'react-big-calendar/lib/css/react-big-calendar.css';
import 'react-big-calendar/lib/addons/dragAndDrop/styles.css';
import './ScheduleCalendar.css';
import type {InterviewSchedule} from '../../types/interviewSchedule';
import {InterviewEvent} from './InterviewEvent';

const localizer = dayjsLocalizer(dayjs);

export interface CalendarScheduleEvent extends InterviewSchedule {
    title: string;
    start: Date;
    end: Date;
}

function resolveWithDragAndDrop(mod: unknown): typeof withDragAndDropImport {
    if (typeof mod === 'function') {
        return mod as typeof withDragAndDropImport;
    }
    if (mod && typeof mod === 'object' && 'default' in mod) {
        return resolveWithDragAndDrop((mod as { default: unknown }).default);
    }
    throw new Error('无法加载 react-big-calendar 拖拽扩展');
}

const withDragAndDrop = resolveWithDragAndDrop(withDragAndDropImport);
const DnDCalendar = withDragAndDrop<CalendarScheduleEvent>(Calendar);

const WEEKDAY_LABELS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'] as const;

interface ScheduleCalendarProps {
    interviews: InterviewSchedule[];
    onSelectEvent: (interview: InterviewSchedule) => void;
    onSelectSlot?: (slotDate: Date) => void;
    view: View;
    onViewChange: (view: View) => void;
    date: Date;
    onDateChange: (date: Date) => void;
    onEventDrop?: (data: EventInteractionArgs<CalendarScheduleEvent>) => void;
    onEventResize?: (data: EventInteractionArgs<CalendarScheduleEvent>) => void;
}

export const ScheduleCalendar: React.FC<ScheduleCalendarProps> = ({
                                                                      interviews = [],
                                                                      onSelectEvent,
                                                                      onSelectSlot,
                                                                      view,
                                                                      onViewChange,
                                                                      date,
                                                                      onDateChange,
                                                                      onEventDrop,
                                                                      onEventResize,
                                                                  }) => {
    const events: CalendarScheduleEvent[] = useMemo(() => {
        return interviews
            .filter((interview) => Boolean(interview.interviewTime) && dayjs(interview.interviewTime).isValid())
            .map((interview) => {
                const start = dayjs(interview.interviewTime).toDate();
                return {
                    ...interview,
                    title: interview.companyName || '未知公司',
                    start,
                    end: dayjs(start).add(60, 'minute').toDate(),
                };
            });
    }, [interviews]);

    const {finalMinTime, finalMaxTime} = useMemo(() => {
        const currentDay = dayjs(date).startOf('day');
        let minHour = 8;
        let maxHour = 22;
        let hasLateEvent = false;

        events.forEach((event) => {
            const eventStart = dayjs(event.start);
            const eventEnd = dayjs(event.end);
            if (!eventStart.isValid() || !eventEnd.isValid()) return;

            const startHour = eventStart.hour();
            const endHour = eventEnd.hour();
            if (startHour < minHour) {
                minHour = Math.max(0, startHour);
            }
            if (endHour > maxHour || (endHour === 0 && eventEnd.isAfter(eventStart, 'day'))) {
                maxHour = 23;
                hasLateEvent = true;
            }
        });

        if (minHour >= maxHour) {
            minHour = 8;
            maxHour = 22;
        }

        const minTime = currentDay.hour(minHour).minute(0).second(0).toDate();
        const maxTime = hasLateEvent
            ? currentDay.hour(23).minute(59).second(59).toDate()
            : currentDay.hour(maxHour).minute(0).second(0).toDate();

        const isValidRange =
            !Number.isNaN(minTime.getTime()) &&
            !Number.isNaN(maxTime.getTime()) &&
            minTime.getTime() < maxTime.getTime();

        return {
            finalMinTime: isValidRange ? minTime : currentDay.hour(8).minute(0).second(0).toDate(),
            finalMaxTime: isValidRange ? maxTime : currentDay.hour(22).minute(0).second(0).toDate(),
        };
    }, [date, events]);

    const formats = useMemo(
        () => ({
            timeGutterFormat: 'HH:mm',
            weekdayFormat: (d: Date) => WEEKDAY_LABELS[d.getDay()],
            dayFormat: (d: Date) => `${dayjs(d).format('MM/DD')} ${WEEKDAY_LABELS[d.getDay()]}`,
            dayHeaderFormat: (d: Date) => `${dayjs(d).format('YYYY年MM月DD日')} ${WEEKDAY_LABELS[d.getDay()]}`,
            eventTimeRangeFormat: ({start, end}: { start: Date; end: Date }) =>
                `${dayjs(start).format('HH:mm')} - ${dayjs(end).format('HH:mm')}`,
        }),
        []
    );

    const calendarComponents = useMemo(
        () => ({
            event: ({event}: { event: CalendarScheduleEvent }) => (
                <InterviewEvent event={event} compact={view === 'month'}/>
            ),
        }),
        [view]
    );

    const handleSelectSlot = (slotInfo: SlotInfo) => {
        if (!onSelectSlot) return;
        const start = slotInfo.start instanceof Date ? slotInfo.start : new Date(slotInfo.start);
        if (Number.isNaN(start.getTime())) return;
        // 月视图点击日期格子时默认落到当天 14:00，避免 00:00
        if (view === 'month') {
            const adjusted = new Date(start.getFullYear(), start.getMonth(), start.getDate(), 14, 0, 0, 0);
            onSelectSlot(adjusted);
            return;
        }
        onSelectSlot(start);
    };

    return (
        <div className="ig-calendar overflow-x-auto">
            <div className={view === 'week' ? 'min-w-170' : ''}>
                <DnDCalendar
                    localizer={localizer}
                    events={events}
                    view={view}
                    onView={onViewChange}
                    date={date}
                    onNavigate={onDateChange}
                    startAccessor="start"
                    endAccessor="end"
                    min={finalMinTime}
                    max={finalMaxTime}
                    step={30}
                    timeslots={2}
                    dayLayoutAlgorithm="no-overlap"
                    popup
                    style={{height: view === 'month' ? 660 : 720}}
                    components={calendarComponents}
                    formats={formats}
                    onSelectEvent={onSelectEvent}
                    onSelectSlot={handleSelectSlot}
                    views={['month', 'week', 'day']}
                    toolbar={false}
                    messages={{
                        today: '今天',
                        previous: '上一页',
                        next: '下一页',
                        month: '月',
                        week: '周',
                        day: '日',
                        agenda: '列表',
                        date: '日期',
                        time: '时间',
                        event: '面试',
                        noEventsInRange: '当前时间范围内暂无面试日程',
                        showMore: (total) => `+ 还有 ${total} 场`,
                    }}
                    onEventDrop={onEventDrop}
                    onEventResize={onEventResize}
                    resizable={false}
                    selectable
                />
            </div>
        </div>
    );
};
