import { useCallback, useEffect, useState } from 'react';
import { Table, Tag, Typography, Empty } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import dayjs from 'dayjs';
import { api, SessionInfo, fmtBytes } from '../api';

export default function SessionsPage() {
  const [sessions, setSessions] = useState<SessionInfo[]>([]);

  const load = useCallback(() => {
    api<SessionInfo[]>('/api/admin/sessions')
      .then(setSessions)
      .catch(() => {});
  }, []);

  useEffect(() => {
    load();
    const t = setInterval(load, 5000);
    return () => clearInterval(t);
  }, [load]);

  const columns: ColumnsType<SessionInfo> = [
    {
      title: '类型',
      dataIndex: 'kind',
      width: 90,
      render: (k: string) =>
        k === 'live' ? <Tag color="red">直播</Tag> : <Tag color="blue">回看</Tag>,
    },
    { title: '频道', dataIndex: 'channel', render: (v: string) => v || '—' },
    {
      title: '目标',
      dataIndex: 'target',
      ellipsis: true,
      render: (v: string) => (
        <Typography.Text style={{ fontSize: 12 }} type="secondary">
          {v.length > 60 ? v.slice(0, 24) + '…' + v.slice(-24) : v}
        </Typography.Text>
      ),
    },
    { title: '客户端', dataIndex: 'clientIP', width: 130, render: (v: string) => v || '—' },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      width: 140,
      render: (v: string) => dayjs(v).format('HH:mm:ss'),
    },
    {
      title: '流量',
      dataIndex: 'bytes',
      width: 100,
      render: (v: number) => fmtBytes(v),
    },
  ];

  if (sessions.length === 0) {
    return <Empty description="当前没有活跃的播放会话" style={{ marginTop: 80 }} />;
  }

  return (
    <Table
      rowKey="id"
      size="middle"
      columns={columns}
      dataSource={sessions}
      pagination={false}
    />
  );
}
