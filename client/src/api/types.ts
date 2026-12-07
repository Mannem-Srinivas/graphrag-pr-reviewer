// Mirrors the server's DTO records (server/src/main/java/com/graphrag/reviewer/dto).

export type JobStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';
export type RiskLevel = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
export type Severity = 'CRITICAL' | 'WARNING' | 'INFO';
export type Category =
  | 'SECURITY'
  | 'PERFORMANCE_N_PLUS_ONE'
  | 'BREAKING_CHANGE'
  | 'BUG'
  | 'EDGE_CASE'
  | 'MAINTAINABILITY';
export type ReviewStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED';
export type GraphNodeKind = 'METHOD' | 'CLASS' | 'FILE';
export type ImpactRole =
  | 'SEED'
  | 'CALLER'
  | 'CALLEE'
  | 'DECLARING_TYPE'
  | 'SUBTYPE'
  | 'SEED_FILE'
  | 'IMPORTER';

export interface IndexingCounts {
  filesTotal: number;
  filesParsed: number;
  filesSkipped: number;
  classes: number;
  methods: number;
  methodsEmbedded: number;
  callEdges: number;
  resolvedCallEdges: number;
}

export interface IndexingJob {
  jobId: string;
  repositoryId: string;
  status: JobStatus;
  branch: string | null;
  commitSha: string | null;
  counts: IndexingCounts;
  errorMessage: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
}

export interface GraphStats {
  files: number;
  classes: number;
  methods: number;
  callEdges: number;
  resolvedCallEdges: number;
  resolvedPercent: number;
}

export interface Repository {
  id: string;
  url: string;
  owner: string;
  name: string;
  defaultBranch: string | null;
  lastCommitSha: string | null;
  lastIndexedAt: string | null;
  latestJob: IndexingJob | null;
  graph: GraphStats;
}

export interface ReviewSummary {
  id: string;
  repositoryId: string;
  prNumber: number;
  prTitle: string | null;
  headSha: string | null;
  triggerSource: 'WEBHOOK' | 'MANUAL';
  status: ReviewStatus;
  riskLevel: RiskLevel | null;
  overallSummary: string | null;
  impactedComponents: string[];
  modelName: string | null;
  githubReviewUrl: string | null;
  changedMethodsCount: number | null;
  totalMs: number | null;
  errorMessage: string | null;
  createdAt: string;
  completedAt: string | null;
}

export interface ReviewComment {
  filePath: string;
  lineNumber: number;
  severity: Severity;
  category: Category;
  issueDescription: string;
  suggestedFix: string | null;
  postedInline: boolean;
}

export interface ReviewDetail {
  review: ReviewSummary;
  llmAttempts: number | null;
  retrievalMs: number | null;
  llmMs: number | null;
  githubReviewId: number | null;
  comments: ReviewComment[];
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface GraphNode {
  id: string;
  kind: GraphNodeKind;
  name: string;
  detail: string;
  filePath: string | null;
  startLine: number | null;
  endLine: number | null;
  role: ImpactRole;
}

export interface GraphEdge {
  source: string;
  target: string;
  type: string;
  resolved: boolean | null;
}

export interface ReviewGraph {
  nodes: GraphNode[];
  links: GraphEdge[];
  truncated: boolean;
}

export interface ChatSource {
  index: number;
  nodeId: string;
  kind: GraphNodeKind;
  name: string;
  filePath: string;
  startLine: number;
  endLine: number;
  score: number | null;
  via: 'semantic' | 'caller' | 'callee';
}

export interface ChatCitation {
  filePath: string;
  startLine: number;
  endLine: number;
  verified: boolean;
}

export interface ChatConversation {
  id: string;
  repositoryId: string;
  title: string;
  createdAt: string;
  updatedAt: string;
}

export interface ChatMessage {
  role: 'user' | 'assistant';
  content: string;
}

export interface ProblemDetail {
  title?: string;
  detail?: string;
  status?: number;
  correlationId?: string;
}
