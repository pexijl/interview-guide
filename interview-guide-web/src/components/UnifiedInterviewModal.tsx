import {useEffect} from 'react';
import {
    type Difficulty,
    DIFFICULTY_OPTIONS,
    type InterviewMode,
    useInterviewConfig,
} from '../hooks/useInterviewConfig';
import {InterviewConfigForm} from './InterviewConfigForm';
import {Button, Modal} from './ui';

export type {InterviewMode, Difficulty};
export {DIFFICULTY_OPTIONS};

export interface UnifiedInterviewConfig {
    mode: InterviewMode;
    skillId: string;
    skillName: string;
    difficulty: Difficulty;
    resumeId?: number;
    resumeText?: string;
    aiProvider?: string;
    questionCount: number;
    techEnabled: boolean;
    projectEnabled: boolean;
    hrEnabled: boolean;
    plannedDuration: number;
    customJdText?: string;
    customCategories?: import('../api/skill').CategoryDTO[];
}

interface UnifiedInterviewModalProps {
    isOpen: boolean;
    onClose: () => void;
    onStart: (config: UnifiedInterviewConfig) => void;
    defaultMode?: InterviewMode;
    defaultResumeId?: number;
    hideModeSwitch?: boolean;
    title?: string;
    subtitle?: string;
    startButtonText?: string;
}

export default function UnifiedInterviewModal({
                                                  isOpen,
                                                  onClose,
                                                  onStart,
                                                  defaultMode = 'text',
                                                  defaultResumeId,
                                                  hideModeSwitch = false,
                                                  title = '开始模拟面试',
                                                  subtitle = '选择面试模式和方向，快速开始',
                                                  startButtonText = '开始面试',
                                              }: UnifiedInterviewModalProps) {
    const config = useInterviewConfig({defaultMode, defaultResumeId, autoLoad: false});

    useEffect(() => {
        if (!isOpen) return;
        config.setMode(defaultMode);
        if (defaultResumeId != null) {
            config.setResumeId(defaultResumeId);
            config.setShowMore(true);
        }
        void config.loadSkills();
        void config.loadResumes();
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [isOpen, defaultMode, defaultResumeId]);

    const handleStart = () => {
        if (config.isCustomStartDisabled) return;
        onStart({
            mode: config.mode,
            skillId: config.skillId,
            skillName: config.selectedSkill?.name || '自定义',
            difficulty: config.difficulty,
            resumeId: config.resumeId,
            aiProvider: config.aiProvider || undefined,
            questionCount: config.questionCount,
            techEnabled: true,
            projectEnabled: true,
            hrEnabled: true,
            plannedDuration: config.plannedDuration,
            customJdText: config.isCustomSkill ? config.parsedCustomJdText : undefined,
            customCategories: config.isCustomSkill ? config.customCategories : undefined,
        });
    };

    return (
        <Modal
            open={isOpen}
            onClose={onClose}
            title={title}
            description={subtitle}
            maxWidthClassName="max-w-2xl"
            footer={
                <>
                    <Button variant="secondary" onClick={onClose}>
                        取消
                    </Button>
                    <Button disabled={config.isCustomStartDisabled} onClick={handleStart}>
                        {startButtonText}
                    </Button>
                </>
            }
        >
            <InterviewConfigForm config={config} hideModeSwitch={hideModeSwitch}/>
        </Modal>
    );
}
