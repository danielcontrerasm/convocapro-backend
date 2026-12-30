CREATE TABLE IF NOT EXISTS question_explanations (
    question_text text NOT NULL,
    answer_text text NOT NULL,
    explanation text NOT NULL,
    review_recommended boolean NOT NULL DEFAULT false
);
