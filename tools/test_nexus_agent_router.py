import json
import unittest
from unittest.mock import Mock, patch
from nexus_agent_router import execute, requested, render, Metrics

class RouterTests(unittest.TestCase):
    def setUp(self):
        self.runtime=Mock()
        self.runtime.run.return_value={"status":"COMPLETED"}
        self.authorize=Mock(return_value=True)
        self.allowed=Mock(return_value=True)
        self.cancelled=Mock(return_value=False)
        self.command="/core local run sample "+"a"*64+"\nowner input"
    def call(self,prompt):
        return execute(prompt,{},self.runtime,self.authorize,self.allowed,self.cancelled)
    def test_exact_route(self):
        self.assertTrue(requested('/core local status'))
        self.assertFalse(requested('/core localize status'))
        self.assertFalse(requested('quote /core local status'))
    def test_read_dispatch(self):
        with patch('nexus_agent_router.CoreRead') as reader:
            reader.return_value.dispatch.return_value={"success":True,"contentItems":[{"text":"{\"data\":1}"}]}
            result=self.call('/core local status')
            self.assertTrue(result['success'])
            self.assertEqual(reader.return_value.dispatch.call_args.args[1],{'action':'status'})
        self.runtime.run.assert_not_called()
    def test_pinned_skill(self):
        self.assertTrue(self.call(self.command)['success'])
        self.authorize.assert_called_once_with('run','sample')
        self.runtime.run.assert_called_once_with('sample','a'*64,'owner input')
    def test_denial_and_malformed(self):
        self.authorize.return_value=False
        self.assertFalse(self.call(self.command)['success'])
        self.assertFalse(self.call('/core local run sample wrong\ninput')['success'])
        self.runtime.run.assert_not_called()
    def test_cancel_and_revocation(self):
        self.cancelled.return_value=True
        self.assertFalse(self.call(self.command)['success'])
        self.cancelled.return_value=False
        self.allowed.side_effect=[True,False]
        self.assertFalse(self.call(self.command)['success'])
        self.runtime.run.assert_not_called()
    def test_runtime_changed(self):
        self.runtime.run.side_effect=ValueError('REGISTRY_CHANGED')
        self.assertEqual(self.call(self.command)['error'],'LOCAL_ROUTE_UNAVAILABLE_OR_CHANGED')
    def test_display_bound(self):
        self.assertEqual(json.loads(render({'data':'a'*7000}))['error'],'LOCAL_DISPLAY_LIMIT')
    def test_metrics(self):
        m=Metrics()
        for i in range(40):m.record('LOCAL_CORE','COMPLETED_ON_BRIDGE',i)
        m.record('CODEX','FAILED_OR_INTERRUPTED',100)
        groups=m.snapshot()['groups']
        self.assertEqual(groups['LOCAL_CORE']['turns'],31)
        self.assertEqual(groups['LOCAL_CORE']['median_ms'],24)
        self.assertEqual(groups['CODEX']['failed_or_stopped'],1)
        self.assertIsNone(groups['CODEX']['median_ms'])

if __name__=='__main__':unittest.main()
