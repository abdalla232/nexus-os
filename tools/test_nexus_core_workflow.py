import json
import unittest
from nexus_core_workflow import eligible, requested, receipts

class CoreWorkflowTests(unittest.TestCase):
    def test_explicit_intent(self):
        self.assertTrue(requested('/core plan check Python'))
        for p in ('/core status', '/core plan ', 'quote /core plan check', '/core planner check', None):
            self.assertFalse(requested(p))

    def test_intersection(self):
        self.assertEqual(eligible('/core plan check', {'python_check','api_anything_read','session_learn'}), {'python_check'})
        self.assertFalse(eligible('/core check', {'python_check'}))
        self.assertFalse(eligible('/core plan check', set()))

    def test_receipts_exclude_raw_logs(self):
        rows = [{'id':'j','script':'python_check','status':'COMPLETED','log':'private'}, {'id':'x','script':'api_anything_read','status':'COMPLETED'}]
        result = receipts({'jobs':rows})
        self.assertEqual(result['jobs'], [{'id':'j','script':'python_check','status':'COMPLETED'}])
        self.assertNotIn('private', json.dumps(result))

    def test_partial_not_success(self):
        job = {'id':'p','script':'multi_step_plan','status':'COMPLETED','log':json.dumps({'workflow':'multi_step_v1','state':'PARTIAL','steps':[{'tool':'python_check','status':'COMPLETED','result':'hidden'},{'tool':'tools_check','status':'PARTIAL'}]})}
        row = receipts({'jobs':[job]})['jobs'][0]
        self.assertEqual(row['workflow_state'], 'PARTIAL')
        self.assertEqual(row['steps'][1]['status'], 'PARTIAL')
        self.assertNotIn('hidden',json.dumps(row))

    def test_invalid_or_external_plan(self):
        job = {'script':'multi_step_plan','status':'COMPLETED','log':'bad'}
        external = dict(job,log=json.dumps({'workflow':'multi_step_v1','state':'COMPLETED','steps':[{'tool':'python_check','status':'COMPLETED'},{'tool':'api_anything_check','status':'COMPLETED'}]}))
        self.assertEqual(receipts({'jobs':[job,external]})['jobs'], [])

    def test_bound(self):
        row={'script':'python_check','status':'COMPLETED'}
        self.assertEqual(len(receipts({'jobs':[row]*30})['jobs']),12)
        self.assertTrue(receipts({'ledger_error':True})['ledger_error'])

if __name__=='__main__':
    unittest.main()
